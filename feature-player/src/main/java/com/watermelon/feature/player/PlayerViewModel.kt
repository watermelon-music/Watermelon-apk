package com.watermelon.feature.player

import android.content.Context
import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.domain.model.Song
import com.watermelon.domain.autoplay.AutoplayEngine
import com.watermelon.domain.autoplay.TransitionTracker
import com.watermelon.domain.model.SubscriptionPlan
import com.watermelon.domain.player.PlaybackCommandDispatcher
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.DownloadRepository
import com.watermelon.domain.model.SongDownloadState
import com.watermelon.domain.repository.LyricsRepository
import com.watermelon.domain.repository.RadioStationRepository
import com.watermelon.domain.repository.StreamingRepository
import com.watermelon.domain.repository.UrlExtractorRepository
import com.watermelon.domain.repository.UserActionsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject

enum class RepeatMode { NONE, ONE, ALL }

data class PlayerUiState(
    /** Name of the playlist or Blend the queue came from ("From …" in the player), if any. */
    val playingFrom: String? = null,
    val isPlaying: Boolean = false,
    val currentTitle: String = "",
    val currentArtist: String = "",
    val artworkUrl: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isBuffering: Boolean = false,
    val errorMessage: String? = null,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val isShuffleOn: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val currentSongId: String = "",
    val isFavorite: Boolean = false,
    val lyrics: String? = null,
    val isLyricsLoading: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadErrorMessage: String? = null,
    /** The playing song is saved on the device (its file exists). */
    val isDownloaded: Boolean = false,
    /** One-off "Already downloaded" notice; the screen offers to open Downloads. */
    val downloadNotice: String? = null,
    val isRadioStream: Boolean = false,
    val isPremium: Boolean = false,
    /** "About the artist" for the playing song (loaded after playback starts). */
    val artist: com.watermelon.domain.model.Artist? = null,
    val adUnitId: String = "ca-app-pub-2012618948788123/8054753408"
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val streamingRepository: StreamingRepository,
    private val urlExtractor: UrlExtractorRepository,
    private val userActionsRepository: UserActionsRepository,
    private val radioStationRepository: RadioStationRepository,
    private val lyricsRepository: LyricsRepository,
    private val catalogRepository: com.watermelon.domain.repository.MusicCatalogRepository,
    private val playlistRepository: com.watermelon.domain.repository.PlaylistRepository,
    private val downloadRepository: com.watermelon.domain.repository.DownloadRepository,
    private val autoplayEngine: AutoplayEngine,
    private val trackInsights: com.watermelon.domain.repository.TrackInsightsRepository,
    private val transitionTracker: TransitionTracker,
    private val commandDispatcher: PlaybackCommandDispatcher,
    private val authRepository: AuthRepository,
    private val sessionStore: com.watermelon.data.session.PlaybackSessionStore
) : ViewModel() {

    /** Song restored from the saved session after the app was closed: loads on the first Play. */
    private var restoredPausedAt: Long? = null

    /** Last real position while playing (songId to ms). */
    private var lastPlayingPosition: Pair<String, Long>? = null

    /** Saves queue + song + position so swiping the app away doesn't lose them. */
    private fun saveSession() {
        if (_uiState.value.isRadioStream || internalQueue.isEmpty() || currentIndex !in internalQueue.indices) return
        val songId = internalQueue[currentIndex].id
        // When the app is swiped away the player is stopped first and may report 0:00, so fall
        // back to the last position seen while it was playing.
        val live = streamingRepository.currentPosition()
        val position = restoredPausedAt
            ?: if (live > 0) live else lastPlayingPosition?.takeIf { it.first == songId }?.second ?: 0L
        sessionStore.save(internalQueue.toList(), currentIndex, position, _uiState.value.playingFrom)
    }

    /** After the app was closed: show the last song paused where it stopped (doesn't auto-play). */
    private fun restoreSavedSession() {
        if (internalQueue.isNotEmpty()) return
        val session = sessionStore.load() ?: return
        val song = session.current ?: return
        internalQueue.addAll(session.queue)
        originalQueue = internalQueue.toList()
        currentIndex = session.index
        restoredPausedAt = session.positionMs
        _queue.value = internalQueue.toList()
        _uiState.update {
            it.copy(
                currentSongId = song.id,
                currentTitle = song.title,
                currentArtist = song.artistName,
                artworkUrl = song.coverUrl.orEmpty(),
                isRadioStream = false,
                isPlaying = false,
                isBuffering = false,
                positionMs = session.positionMs,
                durationMs = song.durationMs,
                playingFrom = session.playingFrom,
                hasNext = currentIndex < internalQueue.size - 1,
                hasPrevious = currentIndex > 0
            )
        }
        commandDispatcher.hasNext = currentIndex < internalQueue.size - 1
        commandDispatcher.hasPrevious = currentIndex > 0
    }

    /** First Play after a restore: load the song and continue from the saved position. */
    private fun startRestoredIfNeeded(): Boolean {
        val at = restoredPausedAt ?: return false
        restoredPausedAt = null
        val song = internalQueue.getOrNull(currentIndex) ?: return false
        if (at > 0) pendingContinue = song.id to at
        playCurrent()
        return true
    }

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _sleepTimerRemainingSeconds = MutableStateFlow<Int?>(null)
    val sleepTimerRemainingSeconds: StateFlow<Int?> = _sleepTimerRemainingSeconds.asStateFlow()

    private val _showAddToPlaylistSheet = MutableStateFlow(false)
    val showAddToPlaylistSheet: StateFlow<Boolean> = _showAddToPlaylistSheet.asStateFlow()

    private val _playlists = MutableStateFlow<List<com.watermelon.domain.model.Playlist>>(emptyList())
    val playlists: StateFlow<List<com.watermelon.domain.model.Playlist>> = _playlists.asStateFlow()

    private val _addToPlaylistMessage = MutableStateFlow<String?>(null)
    val addToPlaylistMessage: StateFlow<String?> = _addToPlaylistMessage.asStateFlow()

    private val internalQueue = mutableListOf<Song>()
    private var originalQueue = listOf<Song>()
    private var currentIndex = -1
    private var currentPlayStartMs: Long = 0L
    private var isShuffleOn = false
    private var repeatMode = RepeatMode.NONE
    private var consecutiveErrors = 0
    private var currentExtractionJob: Job? = null
    private var prefetchJob: Job? = null
    private var insightsJob: Job? = null
    private var insightsSongId: String? = null
    private val MAX_CONSECUTIVE_ERRORS = 3
    private val MAX_NETWORK_RETRIES = 6
    private var recoveryJob: Job? = null
    /** Song id + position to start from on the next [playCurrent] (error recovery). */
    private var pendingResume: Pair<String, Long>? = null
    /** Song id + position for a "Continue Listening" start (a normal play, not a recovery). */
    private var pendingContinue: Pair<String, Long>? = null
    private var pendingPlayingFrom: String? = null

    /** The next [playQueue] comes from the playlist/Blend [name]; any other queue clears it. */
    fun setPlayingFrom(name: String?) {
        pendingPlayingFrom = name
    }
    private val resumePrefs by lazy { context.getSharedPreferences("resume_positions", Context.MODE_PRIVATE) }
    private var lastPositionSaveMs = 0L

    /** Remembers where the current song is, so Continue Listening can pick up from there. */
    private fun saveResumePosition() {
        saveSession()
        val songId = _uiState.value.currentSongId
        if (songId.isBlank() || _uiState.value.isRadioStream) return
        val live = streamingRepository.currentPosition()
        val position = if (live > 0) live else lastPlayingPosition?.takeIf { it.first == songId }?.second ?: 0L
        val duration = streamingRepository.duration().takeIf { it > 0 } ?: internalQueue.getOrNull(currentIndex)?.durationMs ?: 0L
        val edit = resumePrefs.edit()
        // Finished (or barely started) songs start over next time.
        if (position < 10_000 || (duration > 0 && position > duration - 15_000)) edit.remove(songId) else edit.putLong(songId, position)
        edit.apply()
        if (resumePrefs.all.size > 100) {
            resumePrefs.edit().apply { resumePrefs.all.keys.take(resumePrefs.all.size - 100).forEach { remove(it) } }.apply()
        }
    }
    private var lastDatabaseUpdatePositionMs = 0L

    private var positionUpdateJob: Job? = null
    private var currentRadioStation: com.watermelon.domain.model.RadioStation? = null
    private val _isSeeking = MutableStateFlow(false)
    private val _skipPositionUpdatesUntil = MutableStateFlow(0L)

    private fun startPositionUpdates() {
        if (positionUpdateJob?.isActive == true) return
        positionUpdateJob = viewModelScope.launch {
            while (true) {
                if (!_isSeeking.value) {
                    updatePosition()
                }
                if (streamingRepository.isPlaying()) {
                    val pos = streamingRepository.currentPosition()
                    val id = _uiState.value.currentSongId
                    if (pos > 0 && id.isNotBlank()) lastPlayingPosition = id to pos
                }
                // Every 5 s while playing, so a swipe-away loses at most a few seconds.
                if (streamingRepository.isPlaying() && System.currentTimeMillis() - lastPositionSaveMs > 5_000) {
                    lastPositionSaveMs = System.currentTimeMillis()
                    saveResumePosition()
                }
                // Higher frequency while actively playing to keep the slider smooth.
                delay(if (streamingRepository.isPlaying()) 250L else 750L)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    private val listener = object : StreamingRepository.Callback {
        override fun onPlaybackStateChanged(isBuffering: Boolean) {
            _uiState.update { it.copy(isBuffering = isBuffering) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutiveErrors = 0
                onSongPlaying()
                // Remember the new song straight away, not only after 10 s.
                saveSession()
            }
            if (!isPlaying) saveResumePosition()
            // Keep updating even when paused so the slider stays in sync after a seek.
            startPositionUpdates()
            _uiState.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPositionDiscontinuity() {
            updatePosition()
        }

        override fun onDurationChanged(durationMs: Long) {
            _uiState.update { it.copy(durationMs = durationMs) }
        }

        override fun onPlaybackError(error: String, httpStatus: Int?, isNetworkError: Boolean) {
            consecutiveErrors++
            val position = streamingRepository.currentPosition()
            val currentSong = internalQueue.getOrNull(currentIndex)
            Timber.w("Playback error #$consecutiveErrors at ${position}ms: $error")
            if (_uiState.value.isRadioStream || currentSong == null) {
                _uiState.update { it.copy(isBuffering = false, isPlaying = false, errorMessage = "Playback error. Retrying...") }
                if (consecutiveErrors <= MAX_CONSECUTIVE_ERRORS) {
                    viewModelScope.launch {
                        delay(1000)
                        _uiState.update { it.copy(errorMessage = null) }
                        streamingRepository.recover()
                    }
                }
                return
            }
            val songId = currentSong.id
            recoveryJob?.cancel()
            recoveryJob = viewModelScope.launch {
                when {
                    // Connection dropped: retry in place with backoff, keeping the position.
                    isNetworkError && consecutiveErrors <= MAX_NETWORK_RETRIES -> {
                        _uiState.update { it.copy(isBuffering = true, errorMessage = "Connection lost. Reconnecting…") }
                        delay(1000L shl (consecutiveErrors - 1).coerceAtMost(4))
                        _uiState.update { it.copy(errorMessage = null) }
                        streamingRepository.recover()
                    }
                    isNetworkError -> {
                        // Still offline: stop retrying and let the user resume (play retries).
                        _uiState.update { it.copy(isBuffering = false, isPlaying = false, errorMessage = "No internet connection. Tap play to retry.") }
                        consecutiveErrors = 0
                    }
                    // Link expired or refused (403/410…) or a decode/source error: get a fresh
                    // link and continue from the same position.
                    consecutiveErrors <= MAX_CONSECUTIVE_ERRORS -> {
                        _uiState.update { it.copy(isBuffering = true, errorMessage = null) }
                        val sourceUrl = currentSong.audioUrl?.takeIf { it.isNotBlank() }
                            ?: "https://www.youtube.com/watch?v=$songId"
                        urlExtractor.invalidateCache(sourceUrl)
                        delay(500)
                        if (internalQueue.getOrNull(currentIndex)?.id == songId) {
                            pendingResume = songId to position
                            playCurrent()
                        }
                    }
                    // This song genuinely can't be played: say so and move on.
                    hasNextInternal() -> {
                        _uiState.update { it.copy(errorMessage = "Couldn't play \"${currentSong.title}\". Skipping.") }
                        consecutiveErrors = 0
                        delay(1500)
                        _uiState.update { it.copy(errorMessage = null) }
                        playNextInternal()
                    }
                    else -> _uiState.update {
                        it.copy(isBuffering = false, isPlaying = false, errorMessage = "Couldn't play \"${currentSong.title}\".")
                    }
                }
            }
        }

        override fun onPlaybackCompleted() {
            when (repeatMode) {
                RepeatMode.ONE -> {
                    streamingRepository.seekTo(0)
                    streamingRepository.resume()
                }
                RepeatMode.ALL -> {
                    if (hasNextInternal()) {
                        playNextInternal()
                    } else if (internalQueue.isNotEmpty()) {
                        currentIndex = 0
                        playCurrent()
                    }
                }
                RepeatMode.NONE -> {
                    if (hasNextInternal()) {
                        playNextInternal()
                    } else if (internalQueue.size > 1) { // Implicitly repeat playlists by default if they are > 1
                        currentIndex = 0
                        playCurrent()
                    } else {
                        val lastSong = internalQueue.getOrNull(currentIndex)
                        if (lastSong != null) {
                            _uiState.update { it.copy(isBuffering = true) }
                            viewModelScope.launch {
                                smartRefillQueue(lastSong)
                            }
                        } else {
                            _uiState.update { it.copy(isPlaying = false, positionMs = 0) }
                        }
                    }
                }
            }
        }
    }

    init {
        streamingRepository.addListener(listener)
        restoreFromPlayer()
        restoreSavedSession()
        viewModelScope.launch {
            var previous: Map<String, SongDownloadState> = emptyMap()
            downloadRepository.downloadStates.collect { states ->
                val songId = _uiState.value.currentSongId
                val state = states[songId]
                if (state != null && state != previous[songId]) applyDownloadState(songId, state)
                previous = states
            }
        }
        commandDispatcher.onNext = { playNext() }
        commandDispatcher.onPrevious = { playPrevious() }
        loadPlaylists()
        updatePosition()
        // Always run the position updater while the ViewModel is alive; the loop
        // throttles itself when nothing is playing.
        startPositionUpdates()

        authRepository.getCurrentUser()
            .onEach { user ->
                val premium = user?.plan != null && user.plan != SubscriptionPlan.FREE
                _uiState.update { it.copy(isPremium = premium) }
            }
            .catch { /* ignore */ }
            .launchIn(viewModelScope)
    }

    /**
     * The player lives in PlaybackService and outlives this ViewModel. When the app is reopened
     * (e.g. from the media notification) with a song already playing, show it again — otherwise
     * the mini-player stays hidden because this fresh ViewModel has no current song.
     */
    private fun restoreFromPlayer() {
        val now = runCatching { streamingRepository.nowPlaying() }.getOrNull() ?: return
        if (now.title.isBlank() && now.songId == null) return
        val isSong = now.songId != null
        if (isSong) {
            internalQueue.clear()
            internalQueue.add(
                Song(
                    id = now.songId!!,
                    title = now.title,
                    artistId = "",
                    artistName = now.artist,
                    albumId = null,
                    albumName = null,
                    durationMs = streamingRepository.duration(),
                    coverUrl = now.artworkUrl,
                    audioUrl = now.sourceUrl,
                    genre = null,
                    releaseDate = null
                )
            )
            originalQueue = internalQueue.toList()
            currentIndex = 0
            currentPlayStartMs = System.currentTimeMillis()
        }
        _uiState.update {
            it.copy(
                currentSongId = now.songId.orEmpty(),
                isRadioStream = !isSong,
                currentTitle = now.title,
                currentArtist = now.artist,
                artworkUrl = now.artworkUrl,
                isPlaying = streamingRepository.isPlaying(),
                positionMs = streamingRepository.currentPosition(),
                durationMs = streamingRepository.duration()
            )
        }
    }

    private fun loadPlaylists() {
        playlistRepository.getUserPlaylists()
            .catch { /* silently ignore */ }
            .onEach { _playlists.value = it }
            .launchIn(viewModelScope)
    }

    fun onAddToPlaylistClick() {
        _showAddToPlaylistSheet.value = true
    }

    fun onDismissAddToPlaylist() {
        _showAddToPlaylistSheet.value = false
    }

    fun onPlaylistSelected(playlistId: String) {
        val song = internalQueue.getOrNull(currentIndex) ?: return
        viewModelScope.launch {
            val result = playlistRepository.addSongToPlaylist(playlistId, song)
            _addToPlaylistMessage.value = if (result.isSuccess) {
                "Added to playlist"
            } else {
                result.exceptionOrNull()?.message ?: "Failed to add song"
            }
            _showAddToPlaylistSheet.value = false
        }
    }

    fun clearAddToPlaylistMessage() {
        _addToPlaylistMessage.value = null
    }

    fun playSong(song: Song) {
        playQueue(listOf(song), 0)
    }

    /**
     * Plays [songs] from [startIndex]. With [resume] (Continue Listening) the first song starts
     * where it was left, if it was stopped part-way through.
     */
    fun playQueue(songs: List<Song>, startIndex: Int = 0, resume: Boolean = false) {
        if (songs.isEmpty()) return
        _uiState.update { it.copy(playingFrom = pendingPlayingFrom) }
        pendingPlayingFrom = null
        if (resume) {
            songs.getOrNull(startIndex)?.let { song ->
                val saved = resumePrefs.getLong(song.id, 0L)
                if (saved > 0) pendingContinue = song.id to saved
            }
        }
        originalQueue = songs.toList()
        internalQueue.clear()
        internalQueue.addAll(songs)
        currentIndex = startIndex.coerceIn(0, internalQueue.size - 1)
        if (isShuffleOn) {
            shuffleQueue()
        }
        playCurrent()
    }

    fun loadAndPlay(
        sourceUrl: String,
        title: String,
        artist: String,
        artwork: String,
        songId: String = "",
        isRadioStream: Boolean = false,
        durationMs: Long = 0L,
        radioStation: com.watermelon.domain.model.RadioStation? = null,
        startPositionMs: Long = 0L,
        isRecovery: Boolean = false
    ) {
        currentRadioStation = if (isRadioStream) radioStation else null
        if (isRadioStream && radioStation != null) {
            viewModelScope.launch {
                val favs = runCatching { radioStationRepository.getFavoriteStations().first() }.getOrDefault(emptyList())
                val uuid = radioStation.stationuuid ?: "${radioStation.name}_${radioStation.url}"
                val isFav = favs.any { (it.stationuuid ?: "${it.name}_${it.url}") == uuid }
                _uiState.update { it.copy(isFavorite = isFav) }
            }
        }
        currentExtractionJob?.cancel()
        // A recovery reload keeps counting errors so a song that keeps failing is eventually
        // skipped (a retry from 0:00 is still a retry, not a new song).
        if (!isRecovery) consecutiveErrors = 0
        currentExtractionJob = viewModelScope.launch {
            // Show the new song's details right away, before its stream URL is ready, so the
            // previous song's title/artist/artwork never linger next to the new song.
            _uiState.update {
                it.copy(
                    currentTitle = title,
                    currentArtist = artist,
                    artworkUrl = artwork,
                    currentSongId = songId,
                    isBuffering = true,
                    errorMessage = null,
                    isRadioStream = isRadioStream,
                    positionMs = startPositionMs,
                    durationMs = if (durationMs > 0) durationMs else 0L
                ) 
            }
            if (!isRadioStream && songId.isNotBlank()) refreshDownloadState(songId)
            if (sourceUrl.startsWith("content://") ||
                sourceUrl.startsWith("file:") ||
                sourceUrl.startsWith("/")) {
                // Normalize local-file inputs to a canonical URI that ExoPlayer's
                // DefaultDataSource can read for seeking. content:// URIs are passed
                // through as-is so the system content resolver handles them.
                val playUrl = when {
                    sourceUrl.startsWith("content://") -> sourceUrl
                    sourceUrl.startsWith("/") -> android.net.Uri.fromFile(File(sourceUrl)).toString()
                    sourceUrl.startsWith("file:///") -> sourceUrl
                    sourceUrl.startsWith("file://") -> sourceUrl
                    sourceUrl.startsWith("file:/") -> "file:///" + sourceUrl.substringAfter("file:/")
                    else -> sourceUrl
                }
                Timber.d("Local playback requested. playUrl: $playUrl")
                streamingRepository.play(
                    playUrl, title, artist, artwork,
                    cacheKey = songId.takeIf { it.isNotBlank() },
                    sourceUrl = sourceUrl,
                    startPositionMs = startPositionMs
                )
                _uiState.update {
                    it.copy(
                        currentTitle = title,
                        currentArtist = artist,
                        artworkUrl = artwork,
                        currentSongId = songId,
                        isBuffering = false,
                        positionMs = startPositionMs,
                        // Keep any known duration from metadata until the player reports the actual one.
                        durationMs = if (durationMs > 0) durationMs else 0L
                    )
                }
                return@launch
            }
            runCatching {
                val extractResult = urlExtractor.extractAudioUrl(sourceUrl)
                extractResult
                    .onSuccess { directUrl ->
                        val cleanUrl = directUrl.replace(Regex("[?&]range=[^&]*"), "")
                            .replace(Regex("[?&]$"), "")
                        // Songs without a cover (e.g. from a playlist file) use the matched video's thumbnail.
                        val artwork = artwork.ifBlank {
                            urlExtractor.videoIdFor(sourceUrl)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty()
                        }
                        if (artwork.isNotBlank() && songId.isNotBlank()) {
                            // Keep it on the queued song too, so history and Continue Listening show it.
                            val i = internalQueue.indexOfFirst { it.id == songId && it.coverUrl.isNullOrBlank() }
                            if (i >= 0) internalQueue[i] = internalQueue[i].copy(coverUrl = artwork)
                        }
                        streamingRepository.play(
                            cleanUrl, title, artist, artwork,
                            cacheKey = songId.takeIf { !isRadioStream && it.isNotBlank() },
                            sourceUrl = sourceUrl,
                            startPositionMs = startPositionMs
                        )
                        _uiState.update {
                            it.copy(
                                currentTitle = title,
                                currentArtist = artist,
                                artworkUrl = artwork,
                                currentSongId = songId,
                                isBuffering = false,
                                positionMs = startPositionMs,
                                durationMs = if (durationMs > 0) durationMs else 0L
                            )
                        }
                    }
                    .onFailure { e ->
                        _uiState.update {
                            it.copy(isBuffering = false, errorMessage = "Something went wrong. Please try again.")
                        }
                    }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(isBuffering = false, errorMessage = e.localizedMessage ?: "Playback error")
                }
            }
        }
    }

    private fun playCurrent() {
        val song = internalQueue.getOrNull(currentIndex) ?: return
        restoredPausedAt = null
        val recovery = pendingResume?.takeIf { it.first == song.id }
        val recoveryPositionMs = recovery?.second ?: 0L
        pendingResume = null
        val isRecovery = recoveryPositionMs > 0
        val isRetry = recovery != null
        val continuePositionMs = pendingContinue?.takeIf { it.first == song.id }?.second ?: 0L
        pendingContinue = null
        val startPositionMs = if (isRecovery) recoveryPositionMs else continuePositionMs
        if (!isRecovery && _uiState.value.currentSongId.isNotBlank() && _uiState.value.currentSongId != song.id) saveResumePosition()
        val previousId = _uiState.value.currentSongId
        if (currentPlayStartMs > 0 && previousId.isNotBlank() && previousId != song.id) {
            val previousPosition = _uiState.value.positionMs
            val unsavedMs = previousPosition - lastDatabaseUpdatePositionMs
            val previousSong = internalQueue.find { it.id == previousId }
            if (unsavedMs >= 1000L && previousSong != null && !previousSong.isOpenedFile) {
                viewModelScope.launch {
                    runCatching {
                        userActionsRepository.recordRecentlyPlayed(
                            previousSong,
                            unsavedMs.coerceIn(0, previousSong.durationMs)
                        )
                    }
                }
            }
        }
        if (!isRecovery) {
            lastDatabaseUpdatePositionMs = 0L
            currentPlayStartMs = System.currentTimeMillis()
        }
        viewModelScope.launch {
            // Opened files stay private and off the history (their read access is temporary).
            if (!isRecovery && !song.isOpenedFile) {
                runCatching { userActionsRepository.recordRecentlyPlayed(song, 0L) }
                runCatching { transitionTracker.recordPlayStart(song) }
            }
            val favorites = runCatching { userActionsRepository.getFavorites().first() }.getOrDefault(emptyList())
            _uiState.update { 
                it.copy(
                    isFavorite = favorites.any { f -> f.id == song.id },
                    artist = if (it.currentSongId == song.id) it.artist else null,
                    isDownloading = false,
                    isDownloaded = false,
                    positionMs = startPositionMs,
                    durationMs = if (song.durationMs > 0) song.durationMs else 0L
                ) 
            }

            val localPath = runCatching { downloadRepository.getDownloadPath(song.id) }.getOrNull()
            val audioUrl = when {
                localPath == null -> {
                    song.audioUrl?.takeIf { it.isNotBlank() }
                        ?: "https://www.youtube.com/watch?v=${song.id}"
                }
                localPath.startsWith("content://") -> {
                    localPath
                }
                else -> {
                    val localFile = File(localPath)
                    if (localFile.exists()) android.net.Uri.fromFile(localFile).toString()
                    else song.audioUrl?.takeIf { it.isNotBlank() }
                        ?: "https://www.youtube.com/watch?v=${song.id}"
                }
            }
            loadAndPlay(
                sourceUrl = audioUrl,
                title = song.title,
                artist = song.artistName,
                artwork = song.coverUrl ?: "",
                songId = song.id,
                isRadioStream = false,
                durationMs = song.durationMs,
                radioStation = null,
                startPositionMs = startPositionMs,
                isRecovery = isRetry
            )
            if (isRecovery) return@launch
            prefetchNextSongUrl()
            updateQueueState()
            fetchLyrics(song)
        }
    }

    /**
     * Pre-extract the next song's audio URL and download its first ~30s into the
     * audio cache, so skipping via notification / UI starts instantly.
     */
    private fun prefetchNextSongUrl() {
        val nextSong = internalQueue.getOrNull(currentIndex + 1) ?: return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            try {
                val sourceUrl = nextSong.audioUrl?.takeIf { it.isNotBlank() }
                    ?: "https://www.youtube.com/watch?v=${nextSong.id}"
                // Downloaded songs play from disk already; nothing to preload.
                if (runCatching { downloadRepository.getDownloadPath(nextSong.id) }.getOrNull() != null) return@launch
                val directUrl = urlExtractor.extractAudioUrl(sourceUrl).getOrNull() ?: return@launch
                // Give the current song a head start on bandwidth before preloading the next.
                delay(3000)
                streamingRepository.preload(directUrl, nextSong.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Prefetch failed")
            }
        }
    }

    private fun fetchLyrics(song: Song) {
        viewModelScope.launch {
            _uiState.update { it.copy(lyrics = null, isLyricsLoading = true) }
            val result = lyricsRepository.getLyrics(song.artistName, song.title)
            result
                .onSuccess { lyrics ->
                    _uiState.update { it.copy(lyrics = lyrics, isLyricsLoading = false) }
                }
                .onFailure {
                    _uiState.update { it.copy(lyrics = null, isLyricsLoading = false) }
                }
        }
    }

    fun retryCurrent() {
        if (currentIndex in internalQueue.indices) {
            playCurrent()
        }
    }

    fun togglePlayPause() {
        if (startRestoredIfNeeded()) return
        if (streamingRepository.isPlaying()) {
            streamingRepository.pause()
        } else {
            streamingRepository.resume()
        }
    }

    fun resume() {
        if (startRestoredIfNeeded()) return
        if (!streamingRepository.isPlaying()) {
            streamingRepository.resume()
        }
    }

    fun pause() {
        if (streamingRepository.isPlaying()) {
            streamingRepository.pause()
        }
    }

    fun playNext() {
        if (hasNextInternal()) {
            playNextInternal()
        } else {
            val currentSong = internalQueue.getOrNull(currentIndex)
            if (currentSong != null) {
                viewModelScope.launch {
                    smartRefillQueue(currentSong)
                }
            }
        }
    }

    fun playPrevious() {
        if (currentIndex > 0) {
            currentIndex--
            playCurrent()
        } else if (internalQueue.isNotEmpty()) {
            currentIndex = internalQueue.size - 1
            playCurrent()
        }
    }

    fun seekTo(positionMs: Long) {
        val duration = _uiState.value.durationMs
        val clamped = if (duration > 0) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        _skipPositionUpdatesUntil.value = System.currentTimeMillis() + 500
        _uiState.update { it.copy(positionMs = clamped) }
        streamingRepository.seekTo(clamped)
        lastDatabaseUpdatePositionMs = clamped
    }

    fun updatePosition() {
        if (_isSeeking.value) return
        if (System.currentTimeMillis() < _skipPositionUpdatesUntil.value) return
        val pos = streamingRepository.currentPosition().coerceAtLeast(0L)
        val dur = streamingRepository.duration()
        _uiState.update {
            it.copy(
                positionMs = pos,
                durationMs = if (dur > 0) dur else it.durationMs
            )
        }

        val currentSong = internalQueue.getOrNull(currentIndex)
        if (streamingRepository.isPlaying() && currentSong != null && !currentSong.isOpenedFile) {
            val elapsedSinceLastUpdate = pos - lastDatabaseUpdatePositionMs
            if (elapsedSinceLastUpdate >= 10000L) { // 10 seconds
                lastDatabaseUpdatePositionMs = pos
                viewModelScope.launch {
                    runCatching {
                        userActionsRepository.recordRecentlyPlayed(
                            currentSong,
                            elapsedSinceLastUpdate
                        )
                    }
                }
            } else if (elapsedSinceLastUpdate < 0L) {
                lastDatabaseUpdatePositionMs = pos
            }
        }
    }

    fun setSeeking(seeking: Boolean) {
        _isSeeking.value = seeking
    }

    fun setVolume(volume: Float) {
        streamingRepository.setVolume(volume)
    }

    fun toggleShuffle() {
        isShuffleOn = !isShuffleOn
        if (isShuffleOn) {
            shuffleQueue()
        } else {
            val currentSong = internalQueue.getOrNull(currentIndex)
            internalQueue.clear()
            internalQueue.addAll(originalQueue)
            currentIndex = internalQueue.indexOfFirst { it.id == currentSong?.id }.coerceAtLeast(0)
        }
        updateQueueState()
    }

    fun toggleRepeat() {
        repeatMode = when (repeatMode) {
            RepeatMode.NONE -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.NONE
        }
        updateQueueState()
    }

    fun toggleFavorite() {
        if (_uiState.value.isRadioStream) {
            val station = currentRadioStation ?: return
            viewModelScope.launch {
                val uuid = station.stationuuid ?: "${station.name}_${station.url}"
                runCatching {
                    if (_uiState.value.isFavorite) {
                        radioStationRepository.removeFavorite(uuid)
                    } else {
                        radioStationRepository.addFavorite(station)
                    }
                }
                val favs = runCatching { radioStationRepository.getFavoriteStations().first() }.getOrDefault(emptyList())
                _uiState.update { it.copy(isFavorite = favs.any { (it.stationuuid ?: "${it.name}_${it.url}") == uuid }) }
            }
            return
        }
        val song = internalQueue.getOrNull(currentIndex) ?: return
        viewModelScope.launch {
            runCatching {
                if (_uiState.value.isFavorite) {
                    userActionsRepository.removeFromFavorites(song.id)
                } else {
                    userActionsRepository.addToFavorites(song)
                }
            }
            val favorites = runCatching { userActionsRepository.getFavorites().first() }.getOrDefault(emptyList())
            _uiState.update { it.copy(isFavorite = favorites.any { f -> f.id == song.id }) }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        if (index in internalQueue.indices) {
            currentIndex = index
            playCurrent()
        }
    }

    private fun hasNextInternal(): Boolean {
        return currentIndex < internalQueue.size - 1 || (repeatMode == RepeatMode.ALL && internalQueue.isNotEmpty())
    }

    private fun playNextInternal() {
        val previousSong = internalQueue.getOrNull(currentIndex)
        if (currentIndex < internalQueue.size - 1) {
            currentIndex++
            playCurrent()
        } else if (repeatMode == RepeatMode.ALL && internalQueue.isNotEmpty()) {
            currentIndex = 0
            playCurrent()
        }
        val nextSong = internalQueue.getOrNull(currentIndex)
        if (previousSong != null && nextSong != null && previousSong.id != nextSong.id) {
            viewModelScope.launch {
                runCatching { transitionTracker.recordTransition(previousSong.id, nextSong.id) }
            }
        }
    }

    /**
     * Runs once per song, 3 s after it actually starts playing (so it never competes with the
     * song loading): loads "About the artist" + YouTube's "Up next", then tops up the queue.
     */
    private fun onSongPlaying() {
        val song = internalQueue.getOrNull(currentIndex) ?: return
        if (_uiState.value.isRadioStream || insightsSongId == song.id) return
        insightsSongId = song.id
        insightsJob?.cancel()
        insightsJob = viewModelScope.launch {
            delay(3000)
            val insights = trackInsights.load(song)
            if (_uiState.value.currentSongId == song.id) {
                _uiState.update { it.copy(artist = insights?.artist) }
            }
            refillUpcoming(song)
        }
    }

    /** Keep at least 10 songs queued after the current one (autoplay). */
    private suspend fun refillUpcoming(currentSong: Song) {
        val remaining = internalQueue.size - currentIndex - 1
        if (remaining >= 10 || !autoplayEngine.isAutoplayEnabled()) return
        runCatching {
            val excludeIds = internalQueue.map { it.id }.toSet()
            // Ranked across all sources at once (takes a few seconds; the song keeps playing).
            val batch = autoplayEngine.buildUpNext(currentSong, excludeIds, 10 - remaining).toMutableList()
            // Top up one by one only if the ranked pass came back short.
            repeat(10 - remaining - batch.size) {
                autoplayEngine.findNextSong(currentSong, excludeIds + batch.map { it.id })?.let { batch.add(it) }
            }
            if (batch.isNotEmpty() && internalQueue.getOrNull(currentIndex)?.id == currentSong.id) {
                internalQueue.addAll(batch)
                originalQueue = internalQueue.toList()
                updateQueueState()
                prefetchNextSongUrl()
            }
        }
    }

    private fun shuffleQueue() {
        val currentSong = internalQueue.getOrNull(currentIndex)
        internalQueue.shuffle()
        if (currentSong != null) {
            val idx = internalQueue.indexOfFirst { it.id == currentSong.id }
            if (idx > 0) {
                internalQueue.removeAt(idx)
                internalQueue.add(0, currentSong)
            }
        }
        currentIndex = 0
    }

    private fun updateQueueState() {
        _queue.value = internalQueue.toList()
        _uiState.update {
            it.copy(
                hasNext = hasNextInternal(),
                hasPrevious = currentIndex > 0,
                isShuffleOn = isShuffleOn,
                repeatMode = repeatMode,
                currentSongId = internalQueue.getOrNull(currentIndex)?.id ?: ""
            )
        }
        commandDispatcher.hasNext = hasNextInternal()
        commandDispatcher.hasPrevious = currentIndex > 0
    }

    fun checkFavoriteStatus() {
        if (_uiState.value.isRadioStream) {
            val station = currentRadioStation ?: return
            viewModelScope.launch {
                val favs = runCatching { radioStationRepository.getFavoriteStations().first() }.getOrDefault(emptyList())
                val uuid = station.stationuuid ?: "${station.name}_${station.url}"
                _uiState.update { it.copy(isFavorite = favs.any { (it.stationuuid ?: "${it.name}_${it.url}") == uuid }) }
            }
            return
        }
        val song = internalQueue.getOrNull(currentIndex) ?: return
        viewModelScope.launch {
            val favorites = runCatching { userActionsRepository.getFavorites().first() }.getOrDefault(emptyList())
            _uiState.update { it.copy(isFavorite = favorites.any { f -> f.id == song.id }) }
        }
    }

    private fun smartRefillQueue(lastSong: Song) {
        // AutoplayRepositoryImpl maintains an internal batch cache.
        // Calling findNextSong refills the cache automatically when it drops below 10 songs.
        viewModelScope.launch {
            val excludeIds = internalQueue.map { it.id }.toSet()
            val nextSong = runCatching {
                autoplayEngine.findNextSong(lastSong, excludeIds)
            }.getOrNull()
            if (nextSong != null) {
                internalQueue.add(nextSong)
                originalQueue = internalQueue.toList()
                currentIndex++
                playCurrent()
            } else {
                _uiState.update { it.copy(isPlaying = false, positionMs = 0, isBuffering = false) }
            }
        }
    }

    fun startDownload() {
        val song = internalQueue.getOrNull(currentIndex) ?: return
        viewModelScope.launch {
            if (downloadRepository.isDownloaded(song.id)) {
                _uiState.update { it.copy(isDownloaded = true, downloadNotice = "Already downloaded") }
                return@launch
            }
            downloadRepository.enqueue(listOf(song))
        }
    }

    fun clearDownloadNotice() {
        _uiState.update { it.copy(downloadNotice = null) }
    }

    /** Mirrors the download queue's state for the playing song onto the player UI. */
    private fun applyDownloadState(songId: String, state: SongDownloadState) {
        if (_uiState.value.currentSongId != songId) return
        _uiState.update {
            when (state) {
                is SongDownloadState.Downloading -> it.copy(isDownloading = true, downloadProgress = state.progress ?: 0f, isDownloaded = false)
                SongDownloadState.Queued -> it.copy(isDownloading = true, downloadProgress = 0f, isDownloaded = false)
                SongDownloadState.Completed -> it.copy(isDownloading = false, downloadProgress = 1f, isDownloaded = true)
                is SongDownloadState.Failed -> it.copy(isDownloading = false, downloadProgress = 0f, isDownloaded = false, downloadErrorMessage = "Download failed: ${state.message}")
                SongDownloadState.NotDownloaded -> it.copy(isDownloading = false, downloadProgress = 0f, isDownloaded = false)
            }
        }
    }

    private fun refreshDownloadState(songId: String) {
        viewModelScope.launch {
            val state = downloadRepository.stateOf(songId)
            // A failure from an earlier attempt shouldn't pop up again when the song is replayed.
            applyDownloadState(songId, if (state is SongDownloadState.Failed) SongDownloadState.NotDownloaded else state)
        }
    }

    private var sleepTimerJob: Job? = null

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes * 60
            _sleepTimerRemainingSeconds.value = remaining
            while (remaining > 0 && _sleepTimerRemainingSeconds.value != null) {
                delay(1000L)
                remaining--
                _sleepTimerRemainingSeconds.value = remaining
            }
            if (_sleepTimerRemainingSeconds.value != null) {
                streamingRepository.pause()
                _uiState.update { it.copy(isPlaying = false) }
                _sleepTimerRemainingSeconds.value = null
            }
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepTimerRemainingSeconds.value = null
    }

    /**
     * Stop playback and wipe player state. Intended for sign-out so the mini-player
     * doesn't keep showing the previous user's last track.
     */
    fun clearPlayer() {
        currentExtractionJob?.cancel()
        sleepTimerJob?.cancel()
        runCatching { streamingRepository.stop() }
        internalQueue.clear()
        originalQueue = emptyList()
        currentIndex = -1
        consecutiveErrors = 0
        _queue.value = emptyList()
        _sleepTimerRemainingSeconds.value = null
        _uiState.value = PlayerUiState()
        restoredPausedAt = null
        sessionStore.clear()
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearDownloadError() {
        _uiState.update { it.copy(downloadErrorMessage = null) }
    }

    fun isAutoplayEnabled(): Boolean = autoplayEngine.isAutoplayEnabled()

    override fun onCleared() {
        super.onCleared()
        stopPositionUpdates()
        streamingRepository.removeListener(listener)
        commandDispatcher.onNext = null
        commandDispatcher.onPrevious = null
        commandDispatcher.onQueueStateChanged = null
        commandDispatcher.hasNext = false
        commandDispatcher.hasPrevious = false
    }
}
