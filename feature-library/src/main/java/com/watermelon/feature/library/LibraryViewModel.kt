package com.watermelon.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.PlaylistSource
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.SubscriptionPlan
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.PlaylistRepository
import com.watermelon.domain.repository.UserActionsRepository
import com.watermelon.domain.repository.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val downloadRepository: DownloadRepository,
    userActionsRepository: UserActionsRepository,
    private val authRepository: AuthRepository,
    private val blendRepository: com.watermelon.domain.repository.BlendRepository,
    private val friendRequests: com.watermelon.domain.repository.FriendRequestRepository,
    private val responder: com.watermelon.data.inbox.FriendRequestResponder
) : ViewModel() {

    /** Blend requests to you and from you (shown on the Blend tab). */
    val blendRequestsIn = friendRequests.incoming
    val blendRequestsOut = friendRequests.outgoing

    fun refreshRequests() { viewModelScope.launch { friendRequests.refresh() } }

    fun respondToBlend(request: com.watermelon.domain.model.FriendRequest, accept: Boolean) {
        viewModelScope.launch { responder.respond(request, accept)?.let { _createMessage.value = it } }
    }

    fun cancelRequest(request: com.watermelon.domain.model.FriendRequest) {
        viewModelScope.launch {
            friendRequests.cancel(request)
                .onSuccess { _createMessage.value = "Request cancelled" }
                .onFailure { _createMessage.value = "Couldn't cancel. Try again." }
        }
    }

    /** True until the playlists are really known (not a guess based on time). */
    val isLoading: StateFlow<Boolean> = playlistRepository.playlistsReady
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, !playlistRepository.playlistsReady.value)

    val playlists: StateFlow<List<Playlist>> = playlistRepository.getUserPlaylists() as StateFlow<List<Playlist>>

    init {
        syncBlends()
    }

    val favorites: StateFlow<List<Song>> = userActionsRepository.getFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyPlayed: StateFlow<List<Song>> = userActionsRepository.getRecentlyPlayed()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedSongs: StateFlow<List<Song>> = downloadRepository.getDownloads()
        .map { list ->
            list.map { entity ->
                Song(
                    id = entity.songId,
                    title = entity.title,
                    artistId = entity.artist,
                    artistName = entity.artist,
                    albumId = null,
                    albumName = null,
                    durationMs = 0L,
                    coverUrl = entity.coverUrl,
                    audioUrl = entity.localFilePath,
                    genre = null,
                    releaseDate = null
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun deleteDownload(songId: String) {
        viewModelScope.launch {
            downloadRepository.deleteDownload(songId)
        }
    }

    val userPlan: StateFlow<SubscriptionPlan> = authRepository.getCurrentUser()
        .map { it?.plan ?: SubscriptionPlan.FREE }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SubscriptionPlan.FREE)

    /** Created + blended playlists are capped at 5; imports never count. */
    val createdCount: StateFlow<Int> = playlists
        .map { list -> list.count { it.source.countsTowardLimit && !it.isSharedWithMe } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val canCreatePlaylist: StateFlow<Boolean> = createdCount
        .map { it < PlaylistSource.CREATED_LIMIT }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    /** Counted now: [canCreatePlaylist] only updates while a screen watches it. */
    private fun atLimit() = playlists.value.count { it.source.countsTowardLimit && !it.isSharedWithMe } >= PlaylistSource.CREATED_LIMIT

    suspend fun createPlaylist(name: String, description: String?): Result<Playlist> {
        if (atLimit()) {
            return Result.failure(IllegalStateException("You can create up to ${PlaylistSource.CREATED_LIMIT} playlists. Imports are unlimited."))
        }
        return playlistRepository.createPlaylist(name, description, coverUrl = null).also {
            it.onSuccess { _createMessage.value = "Playlist created" }
            it.onFailure { e -> _createMessage.value = e.message ?: "Failed to create playlist" }
        }
    }

    /** Messages wait their turn: two actions finishing together both get shown. */
    private inner class Messages {
        private val waiting = MutableStateFlow<List<String>>(emptyList())
        val shown: StateFlow<String?> = waiting.map { it.firstOrNull() }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
        var value: String?
            get() = shown.value
            set(message) = waiting.update { if (message == null) it.drop(1) else if (message in it) it else it + message }
    }

    private val _createMessage = Messages()
    val createMessage: StateFlow<String?> = _createMessage.shown

    fun clearCreateMessage() {
        _createMessage.value = null
    }

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    /** A link shared into Watermelon from YouTube/Spotify, waiting to be confirmed in the import dialog. */
    val pendingImport: StateFlow<String?> = PlaylistLinks.pendingImport.asStateFlow()

    fun consumePendingImport() {
        PlaylistLinks.pendingImport.value = null
    }

    // ── Shared playlists (QR codes / links) ───────────────────────────────

    /** A playlist QR/link opened from outside the app, waiting for the Library. */
    val pendingShared: StateFlow<String?> = PlaylistLinks.pendingShared.asStateFlow()

    fun consumePendingShared() {
        PlaylistLinks.pendingShared.value = null
    }

    private val _isAddingShared = MutableStateFlow(false)
    val isAddingShared: StateFlow<Boolean> = _isAddingShared.asStateFlow()

    /**
     * Adds a friend's playlist (from its QR code or link) to this account. Opens it directly if it
     * is already one of the user's own playlists.
     */
    fun addSharedPlaylist(text: String, onReady: (Playlist) -> Unit) {
        // An invite to a collaborative playlist: join it instead of copying it.
        PlaylistLinks.collabInvite(text)?.let { (id, _) ->
            if (_isAddingShared.value) return
            viewModelScope.launch {
                _isAddingShared.value = true
                ownPlaylist(id)?.let { _isAddingShared.value = false; onReady(it); return@launch }
                playlistRepository.joinCollaborative(text)
                    .onSuccess { playlist ->
                        _createMessage.value = "You joined \"${playlist.name}\" · you can add and remove songs"
                        onReady(playlist)
                    }
                    .onFailure { e -> _createMessage.value = e.message ?: "Couldn't join that playlist" }
                _isAddingShared.value = false
            }
            return
        }
        val (id, code) = PlaylistLinks.sharedPlaylist(text) ?: run {
            _createMessage.value = "That QR code isn't a Watermelon playlist"
            return
        }
        if (_isAddingShared.value) return
        viewModelScope.launch {
            _isAddingShared.value = true
            ownPlaylist(id)?.let { _isAddingShared.value = false; onReady(it); return@launch }
            playlistRepository.copySharedPlaylist(id, code)
                .onSuccess { playlist ->
                    _createMessage.value = "Added \"${playlist.name}\" (${playlist.songs.size} songs)"
                    onReady(playlist)
                }
                .onFailure { e -> _createMessage.value = e.message ?: "Couldn't add that playlist" }
            _isAddingShared.value = false
        }
    }

    /** The user's own playlist [id]. Waits for the list first: right after a cold start it is still empty. */
    private suspend fun ownPlaylist(id: String): Playlist? {
        kotlinx.coroutines.withTimeoutOrNull(15_000) { playlistRepository.playlistsReady.first { it } }
        return playlists.value.firstOrNull { it.id == id }
    }

    // ── Blend ──────────────────────────────────────────────────────────────

    /** A friend's id from an opened Blend invite link, waiting for the Blend sheet. */
    val pendingBlend: StateFlow<String?> = PlaylistLinks.pendingBlend.asStateFlow()

    fun consumePendingBlend() {
        PlaylistLinks.pendingBlend.value = null
    }

    /** Invite link a friend opens to Blend with this user. */
    suspend fun blendInviteLink(): String? = blendRepository.inviteLink()

    /** Sharing a Blend sends the Blend invite, so the friend gets their own copy of it. */
    fun shareBlend(onLink: (String) -> Unit) {
        viewModelScope.launch {
            blendRepository.inviteLink()?.let(onLink) ?: run { _createMessage.value = "Sign in to share a Blend" }
        }
    }

    private val _isBlending = MutableStateFlow(false)
    val isBlending: StateFlow<Boolean> = _isBlending.asStateFlow()

    /** Creates a Blend with the friend in [linkOrCode]; [onCreated] opens it. */
    fun joinBlend(linkOrCode: String, onFailed: () -> Unit = {}, onCreated: (Playlist) -> Unit) {
        val linkPartner = PlaylistLinks.blendPartnerId(linkOrCode)
        val byUsername = linkPartner == null && com.watermelon.domain.importer.Usernames.looksLikeUsername(linkOrCode)
        when {
            linkPartner == null && !byUsername -> {
                _createMessage.value = "Type your friend's username or paste their Blend link"
                onFailed(); return
            }
            atLimit() -> {
                _createMessage.value = "You can create up to ${PlaylistSource.CREATED_LIMIT} playlists (Blends count). Delete one to make room."
                onFailed(); return
            }
            _isBlending.value -> return
        }
        viewModelScope.launch {
            _isBlending.value = true
            // By username: ask first. The Blend is made when they accept (from their bell).
            if (linkPartner == null) {
                val name = com.watermelon.domain.importer.Usernames.clean(linkOrCode)
                val sent = friendRequests.sendBlend(name)
                val unavailable = sent.exceptionOrNull() is com.watermelon.domain.model.RequestsUnavailableException
                if (!unavailable) {
                    sent.onSuccess { _createMessage.value = "Blend request sent to @$name. It appears here when they accept." }
                        .onFailure { _createMessage.value = it.message ?: "Couldn't send the request" }
                    _isBlending.value = false
                    onFailed(); return@launch
                }
                // Requests aren't set up on the server yet: make the Blend straight away (old behaviour).
                val partner = blendRepository.userIdForUsername(name)
                if (partner == null) {
                    _createMessage.value = "No Watermelon user called @$name"
                    _isBlending.value = false
                    onFailed(); return@launch
                }
                blendRepository.create(partner)
                    .onSuccess { playlist -> _createMessage.value = "Blend ready: ${playlist.songs.size} songs"; onCreated(playlist) }
                    .onFailure { e -> _createMessage.value = e.message ?: "Couldn't create the Blend"; onFailed() }
                _isBlending.value = false
                return@launch
            }
            val partnerId = linkPartner
            blendRepository.create(partnerId)
                .onSuccess { playlist ->
                    _createMessage.value = "Blend ready: ${playlist.songs.size} songs"
                    onCreated(playlist)
                }
                .onFailure { e ->
                    _createMessage.value = e.message ?: "Couldn't create the Blend"
                    onFailed()
                }
            _isBlending.value = false
        }
    }

    /** Imports a YouTube / YouTube Music / Spotify link as a new playlist; [onImported] opens it. */
    fun importFromLink(text: String, onFailed: () -> Unit = {}, onImported: (Playlist) -> Unit) {
        val link = PlaylistLinks.findSupportedLink(text.trim())
        if (link == null) {
            _createMessage.value = "Paste a YouTube, YouTube Music, Spotify or JioSaavn playlist link"
            return
        }
        if (_isImporting.value) {
            _createMessage.value = "Another import is still running. Import this link when it's done."
            return
        }
        viewModelScope.launch {
            _isImporting.value = true
            playlistRepository.importFromLink(link)
                .onSuccess { (playlist, skipped) ->
                    _createMessage.value = "Imported ${playlist.songs.size} songs into \"${playlist.name}\"" +
                        if (skipped > 0) " · skipped $skipped that aren't music" else ""
                    onImported(playlist)
                }
                .onFailure { e ->
                    _createMessage.value = e.message ?: "Import failed"
                    onFailed()
                }
            _isImporting.value = false
        }
    }

    fun hasPhoneMusicPermission(): Boolean = playlistRepository.hasPhoneMusicPermission()

    /** Playlist (kept on this phone) from audio files the user picked. */
    fun importFromPhoneFiles(uris: List<String>, onImported: (Playlist) -> Unit) {
        if (uris.isEmpty() || _isImporting.value) return
        viewModelScope.launch {
            _isImporting.value = true
            playlistRepository.importFromPhoneFiles(uris)
                .onSuccess { (playlist, summary) -> _createMessage.value = summary; onImported(playlist) }
                .onFailure { e -> _createMessage.value = e.message ?: "Import failed" }
            _isImporting.value = false
        }
    }

    /** Playlist (kept on this phone) from an .m3u / .m3u8 / .pls file. */
    fun importPhonePlaylistFile(uri: String, onImported: (Playlist) -> Unit) {
        if (_isImporting.value) return
        viewModelScope.launch {
            _isImporting.value = true
            playlistRepository.importPhonePlaylistFile(uri)
                .onSuccess { (playlist, summary) -> _createMessage.value = summary; onImported(playlist) }
                .onFailure { e -> _createMessage.value = e.message ?: "Import failed" }
            _isImporting.value = false
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            val isBlend = playlists.value.firstOrNull { it.id == playlistId }?.source == PlaylistSource.BLEND
            // Deleting a Blend removes it for the friend too.
            val result = if (isBlend) blendRepository.delete(playlistId) else playlistRepository.deletePlaylist(playlistId)
            result.onFailure { _createMessage.value = if (isBlend) it.message ?: "Couldn't delete the Blend" else "Couldn't delete the playlist. Try again." }
        }
    }

    /** Picks up Blends a friend started or deleted, and refreshes week-old ones. */
    fun syncBlends() {
        viewModelScope.launch { blendRepository.sync() }
    }

    fun sharePlaylist(playlistId: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            playlistRepository.sharePlaylist(playlistId)
                .onSuccess { onResult(it) }
                .onFailure { _createMessage.value = it.message ?: "Couldn't share that playlist" }
        }
    }

    fun shareLink(playlistId: String, code: String): String = playlistRepository.shareLink(playlistId, code)

    fun editPlaylist(playlistId: String, name: String, description: String?) {
        viewModelScope.launch {
            playlistRepository.editPlaylist(playlistId, name, description)
        }
    }

    fun removeSongFromPlaylist(playlistId: String, songId: String) {
        viewModelScope.launch {
            playlistRepository.removeSongFromPlaylist(playlistId, songId)
        }
    }

    fun addSongToPlaylist(playlistId: String, song: Song) {
        viewModelScope.launch {
            playlistRepository.addSongToPlaylist(playlistId, song)
        }
    }
}
