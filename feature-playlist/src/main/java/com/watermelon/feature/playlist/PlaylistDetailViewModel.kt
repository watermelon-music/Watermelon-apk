package com.watermelon.feature.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.PlaylistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlaylistDetailViewModel @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val authRepository: AuthRepository,
    private val downloadRepository: com.watermelon.domain.repository.DownloadRepository,
    private val blendRepository: com.watermelon.domain.repository.BlendRepository
) : ViewModel() {

    // ── Collaborative playlists ──
    private val _members = MutableStateFlow<List<com.watermelon.domain.model.PlaylistMember>>(emptyList())
    val members: StateFlow<List<com.watermelon.domain.model.PlaylistMember>> = _members.asStateFlow()

    private val _isUpdatingCollab = MutableStateFlow(false)
    val isUpdatingCollab: StateFlow<Boolean> = _isUpdatingCollab.asStateFlow()

    private fun loadMembers(playlist: Playlist) {
        if (!playlist.isCollaborative) { _members.value = emptyList(); return }
        viewModelScope.launch {
            playlistRepository.getMembers(playlist.id).onSuccess { _members.value = it }
        }
    }

    /** Owner: turn collaboration on or off (off removes everyone who joined). */
    fun setCollaborative(enabled: Boolean) {
        val id = _playlist.value?.id ?: return
        if (_isUpdatingCollab.value) return
        viewModelScope.launch {
            _isUpdatingCollab.value = true
            playlistRepository.setCollaborative(id, enabled)
                .onSuccess {
                    _playlist.value = it
                    loadMembers(it)
                    _downloadMessage.value = if (enabled) "Collaborative on · invite friends to add songs" else "Collaborative off · collaborators removed"
                }
                .onFailure { _downloadMessage.value = it.message ?: "Couldn't change that. Try again." }
            _isUpdatingCollab.value = false
        }
    }

    /**
     * A link friends can open to get this playlist. Your own playlists get a share code (without
     * it the server treats the playlist as private); public ones need none.
     */
    fun shareLink(onLink: (String) -> Unit) {
        val p = _playlist.value ?: return
        viewModelScope.launch {
            val mine = !p.isSharedWithMe && p.ownerId == authRepository.getCurrentUserId()
            when {
                // A Blend is private to each person: share the invite so the friend gets their own copy.
                mine && p.source == com.watermelon.domain.model.PlaylistSource.BLEND ->
                    blendRepository.inviteLink()?.let(onLink)
                        ?: run { _downloadMessage.value = "Sign in to share a Blend" }
                mine -> playlistRepository.sharePlaylist(p.id)
                    .onSuccess { code -> onLink(playlistRepository.shareLink(p.id, code)) }
                    .onFailure { _downloadMessage.value = "Couldn't create a share link. Try again." }
                p.shareCode != null -> onLink(playlistRepository.shareLink(p.id, p.shareCode!!))
                else -> _downloadMessage.value = "Only the owner can share this playlist"
            }
        }
    }

    /** Owner: adds a friend by username; [onDone] clears the field when it worked. */
    fun addCollaborator(username: String, onDone: () -> Unit) {
        val id = _playlist.value?.id ?: return
        if (_isUpdatingCollab.value) return
        viewModelScope.launch {
            _isUpdatingCollab.value = true
            playlistRepository.addCollaboratorByUsername(id, username)
                .onSuccess {
                    playlistRepository.getPlaylistById(id).getOrNull()?.let { updated ->
                        _playlist.value = updated
                        loadMembers(updated)
                    }
                    _downloadMessage.value = "Invite sent to @${com.watermelon.domain.importer.Usernames.clean(username)}. They join when they accept."
                    onDone()
                }
                .onFailure { _downloadMessage.value = it.message ?: "Couldn't add that person" }
            _isUpdatingCollab.value = false
        }
    }

    /** The invite link friends open to join (owner of a collaborative playlist only). */
    fun collabInviteLink(): String? = _playlist.value?.let(playlistRepository::collabInviteLink)

    /** Collaborator: leave this playlist; [onLeft] closes the screen. */
    fun leaveCollaborative(onLeft: () -> Unit) {
        val id = _playlist.value?.id ?: return
        viewModelScope.launch {
            playlistRepository.deletePlaylist(id)
                .onSuccess { onLeft() }
                .onFailure { _downloadMessage.value = "Couldn't leave the playlist. Try again." }
        }
    }

    /** Who this Blend is with (both people's photos), or null for other playlists. */
    private val _blendInfo = MutableStateFlow<com.watermelon.domain.model.BlendInfo?>(null)
    val blendInfo: StateFlow<com.watermelon.domain.model.BlendInfo?> = _blendInfo.asStateFlow()

    private val _isRefreshingBlend = MutableStateFlow(false)
    val isRefreshingBlend: StateFlow<Boolean> = _isRefreshingBlend.asStateFlow()

    private fun loadBlendInfo(playlist: Playlist) {
        if (playlist.source != com.watermelon.domain.model.PlaylistSource.BLEND) {
            _blendInfo.value = null
            return
        }
        viewModelScope.launch { _blendInfo.value = blendRepository.infoForPlaylist(playlist.id) }
    }

    /** Rebuilds this Blend now from both people's latest taste. */
    fun refreshBlend() {
        val id = _playlist.value?.id ?: return
        if (_isRefreshingBlend.value) return
        viewModelScope.launch {
            _isRefreshingBlend.value = true
            blendRepository.sync(force = true)
                .onSuccess { _downloadMessage.value = "Blend refreshed" }
                .onFailure { _downloadMessage.value = "Couldn't refresh the Blend. Try again." }
            loadPlaylist(id)
            _isRefreshingBlend.value = false
        }
    }

    /** Progress of the running (or last) "download playlist" batch. */
    val downloadProgress: StateFlow<com.watermelon.domain.model.PlaylistDownloadProgress?> = downloadRepository.playlistProgress

    /** Ids of songs saved on the device, to show how much of this playlist is offline. */
    val downloadedIds: StateFlow<Set<String>> = downloadRepository.getDownloads()
        .map { list -> list.map { it.songId }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _downloadMessage = MutableStateFlow<String?>(null)
    val downloadMessage: StateFlow<String?> = _downloadMessage.asStateFlow()

    /** Queues every song of the playlist that isn't downloaded yet, in playlist order. */
    fun downloadPlaylist() {
        val current = _playlist.value ?: return
        val songs = current.songs.map { it.toSong() }
        if (songs.isEmpty()) return
        viewModelScope.launch {
            val result = downloadRepository.enqueue(songs, playlistName = current.name)
            _downloadMessage.value = when {
                result.queued == 0 -> "All ${songs.size} songs are already downloaded"
                result.alreadyDownloaded > 0 -> "Downloading ${result.queued} songs · ${result.alreadyDownloaded} already downloaded"
                else -> "Downloading ${result.queued} songs"
            }
        }
    }

    fun cancelDownload() = downloadRepository.cancelAll()

    /** Removes podcasts, trailers, vlogs and other non-songs from this (owned) playlist. */
    fun removeNonMusic() {
        val id = _playlist.value?.id ?: return
        viewModelScope.launch {
            playlistRepository.removeNonMusic(id)
                .onSuccess { n ->
                    _downloadMessage.value = if (n == 1) "Removed 1 video that isn't a song" else "Removed $n videos that aren't songs"
                    loadPlaylist(id)
                }
                .onFailure { _downloadMessage.value = "Couldn't clean up this playlist. Try again." }
        }
    }

    fun retryFailedDownloads() {
        viewModelScope.launch { downloadRepository.retryFailed() }
    }

    fun clearDownloadMessage() {
        _downloadMessage.value = null
    }

    private val _playlist = MutableStateFlow<Playlist?>(null)
    val playlist: StateFlow<Playlist?> = _playlist.asStateFlow()

    val currentUserId: StateFlow<String?> = authRepository.getCurrentUser()
        .map { it?.id }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private var loadJob: Job? = null

    fun loadPlaylist(id: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            playlistRepository.getPlaylistById(id)
                .onSuccess { remote ->
                    _playlist.value = remote
                    loadBlendInfo(remote)
                    loadMembers(remote)
                    val currentUserIdVal = authRepository.getCurrentUserId()
                    if (remote.ownerId == currentUserIdVal || remote.isSharedWithMe ||
                        remote.source == com.watermelon.domain.model.PlaylistSource.PHONE
                    ) {
                        playlistRepository.getUserPlaylists()
                            .map { playlists -> playlists.find { it.id == id } }
                            .collect { local ->
                                if (local != null) {
                                    _playlist.value = local
                                }
                            }
                    }
                }
                .onFailure {
                    _playlist.value = null
                }
        }
    }

    fun removeSong(playlistId: String, songId: String) {
        viewModelScope.launch {
            playlistRepository.removeSongFromPlaylist(playlistId, songId)
        }
    }

    fun importPlaylist(playlist: Playlist) {
        viewModelScope.launch {
            playlistRepository.createPlaylist(
                name = playlist.name,
                description = playlist.description,
                coverUrl = playlist.coverUrl
            ).onSuccess { newPlaylist ->
                val songs = playlist.songs.map { playlistSong ->
                    Song(
                        id = playlistSong.songId,
                        title = playlistSong.title,
                        artistId = "",
                        artistName = playlistSong.artist,
                        albumId = null,
                        albumName = null,
                        durationMs = 0L,
                        coverUrl = playlistSong.coverUrl ?: "",
                        audioUrl = playlistSong.audioUrl ?: "",
                        genre = "",
                        releaseDate = ""
                    )
                }
                playlistRepository.addSongsToPlaylist(newPlaylist.id, songs)
                loadPlaylist(newPlaylist.id)
            }
        }
    }
}
