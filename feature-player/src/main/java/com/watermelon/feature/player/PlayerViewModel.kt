package com.watermelon.feature.player

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.devices.LinkCommand
import com.watermelon.data.devices.LinkState
import com.watermelon.data.devices.LinkedDevice
import com.watermelon.data.devices.LocalPlayer
import com.watermelon.data.devices.RemoteControl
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val lyrics: com.watermelon.domain.model.Lyrics? = null,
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
    private val sessionStore: com.watermelon.data.session.PlaybackSessionStore,
    cloud: com.watermelon.data.cloud.CloudClient
) : ViewModel() {

    /**
     * Where the current song is between "chosen" and "in the audio engine". This is the one place
     * that says so. Until it is [Loaded] the engine still holds the previous song (paused), so its
     * position, errors and end must not be taken for the current song's.
     */
    private sealed interface Stage {
        /** Nothing chosen. */
        data object Empty : Stage
        /** Shown paused after the app was reopened; loads on the first Play. */
        data class Restored(val startAtMs: Long) : Stage
        /** Its link is being found. */
        data class Loading(val startAtMs: Long) : Stage
        data object Loaded : Stage
        /** It couldn't be loaded; Play tries again. */
        data class Failed(val startAtMs: Long) : Stage
    }

    private var stage: Stage = Stage.Empty

    /** Whether a song that is still loading should start by itself (false once the user pauses). */
    private var wantsToPlay = true

    /** Last real position while playing (songId to ms). */
    private var lastPlayingPosition: Pair<String, Long>? = null

    /** The engine's position, if it really holds [songId]. */
    private fun enginePosition(songId: String): Long? =
        if (streamingRepository.nowPlaying()?.songId == songId) streamingRepository.currentPosition() else null

    /** Position of the queue's current song, whatever stage it is in. */
    private fun positionOf(songId: String): Long = when (val s = stage) {
        is Stage.Restored -> s.startAtMs
        is Stage.Loading -> s.startAtMs
        is Stage.Failed -> s.startAtMs
        // When the app is swiped away the player is stopped first and may report 0:00, so fall
        // back to the last position seen while it was playing.
        Stage.Loaded, Stage.Empty -> enginePosition(songId)?.takeIf { it > 0 }
            ?: lastPlayingPosition?.takeIf { it.first == songId }?.second ?: 0L
    }

    /** Saves queue + song + position so swiping the app away doesn't lose them. */
    private fun saveSession() {
        if (_uiState.value.isRadioStream || currentIndex !in internalQueue.indices) return
        sessionStore.save(internalQueue.toList(), currentIndex, positionOf(internalQueue[currentIndex].id), _uiState.value.playingFrom)
    }

    /** After the app was closed: show the last song paused where it stopped (doesn't auto-play). */
    private fun restoreSavedSession() {
        val session = sessionStore.load() ?: return
        val song = session.current ?: return
        internalQueue.addAll(session.queue)
        originalQueue = internalQueue.toList()
        currentIndex = session.index
        stage = Stage.Restored(session.positionMs)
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
                playingFrom = session.playingFrom
            )
        }
        updateQueueState()
    }

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    /** songId → why autoplay added it to this queue. */
    private val _reasons = MutableStateFlow<Map<String, String>>(emptyMap())
    val reasons: StateFlow<Map<String, String>> = _reasons.asStateFlow()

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
    private var isShuffleOn = false
    private var repeatMode = RepeatMode.NONE
    private var consecutiveErrors = 0
    /** Loading the current song. Choosing another song cancels it, and with it any late result. */
    private var playJob: Job? = null
    /** Waiting to retry or skip after an error. */
    private var recoveryJob: Job? = null
    /** Looking for a song to continue with at the end of the queue. */
    private var refillJob: Job? = null
    private var lyricsJob: Job? = null
    private var prefetchJob: Job? = null
    private var insightsJob: Job? = null
    private var insightsSongId: String? = null
    private val meter = ListeningMeter()
    /** History writes, one after the other, so a song's time never lands on the next song's play. */
    private var historyJob: Job? = null
    private val MAX_CONSECUTIVE_ERRORS = 3
    private val MAX_NETWORK_RETRIES = 6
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
        if (songId.isBlank() || _uiState.value.isRadioStream || stage != Stage.Loaded) return
        val position = positionOf(songId)
        val duration = streamingRepository.duration().takeIf { it > 0 } ?: _uiState.value.durationMs
        val edit = resumePrefs.edit()
        // Finished (or barely started) songs start over next time.
        if (position < 10_000 || (duration > 0 && position > duration - 15_000)) edit.remove(songId) else edit.putLong(songId, position)
        edit.apply()
        if (resumePrefs.all.size > 100) {
            resumePrefs.edit().apply { resumePrefs.all.keys.take(resumePrefs.all.size - 100).forEach { remove(it) } }.apply()
        }
    }

    /** Adds a play ([listenedMs] = 0) or more listened time to the history. */
    private fun recordHistory(song: Song, listenedMs: Long) {
        // Opened files stay private and off the history (their read access is temporary).
        if (song.isOpenedFile) return
        val before = historyJob
        historyJob = viewModelScope.launch {
            before?.join()
            runCatching { userActionsRepository.recordRecentlyPlayed(song, listenedMs) }
            if (listenedMs == 0L) runCatching { transitionTracker.recordPlayStart(song) }
        }
    }

    /** Saves the time heard since last time, once it is at least [minMs]. */
    private fun creditListening(minMs: Long) {
        meter.take(
            streamingRepository.nowPlaying()?.songId, streamingRepository.currentPosition(), minMs, SystemClock.elapsedRealtime()
        )?.let { (song, ms) -> recordHistory(song, ms) }
    }

    private var positionUpdateJob: Job? = null
    private var currentRadioStation: com.watermelon.domain.model.RadioStation? = null
    private val _skipPositionUpdatesUntil = MutableStateFlow(0L)

    private fun startPositionUpdates() {
        if (positionUpdateJob?.isActive == true) return
        positionUpdateJob = viewModelScope.launch {
            while (true) {
                val playing = stage == Stage.Loaded && streamingRepository.isPlaying()
                updatePosition()
                if (playing) {
                    val pos = streamingRepository.currentPosition()
                    streamingRepository.nowPlaying()?.songId?.let { if (pos > 0) lastPlayingPosition = it to pos }
                    // Every 5 s while playing, so a swipe-away loses at most a few seconds.
                    if (System.currentTimeMillis() - lastPositionSaveMs > 5_000) {
                        lastPositionSaveMs = System.currentTimeMillis()
                        saveResumePosition()
                    }
                }
                // Higher frequency while actively playing to keep the slider smooth.
                delay(if (playing) 250L else 750L)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    private val listener = object : StreamingRepository.Callback {
        override fun onPlaybackStateChanged(isBuffering: Boolean) {
            if (stage == Stage.Loaded) _uiState.update { it.copy(isBuffering = isBuffering) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && stage != Stage.Loaded) {
                // Play pressed in the notification while the engine still holds the previous song.
                streamingRepository.pause()
                resume()
                return
            }
            if (isPlaying) {
                consecutiveErrors = 0
                onSongPlaying()
                // Remember the new song straight away, not only after 10 s.
                saveSession()
            } else if (stage == Stage.Loaded) {
                saveResumePosition()
            }
            // Keep updating even when paused so the slider stays in sync after a seek.
            startPositionUpdates()
            _uiState.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPositionDiscontinuity() {
            updatePosition()
        }

        override fun onDurationChanged(durationMs: Long) {
            if (stage == Stage.Loaded) _uiState.update { it.copy(durationMs = durationMs) }
        }

        override fun onPlaybackError(error: String, httpStatus: Int?, isNetworkError: Boolean) {
            if (stage != Stage.Loaded) return // the previous song's
            if (!streamingRepository.playWhenReady()) {
                // Paused: nothing to rescue now, Play loads it again.
                _uiState.update { it.copy(isBuffering = false) }
                return
            }
            consecutiveErrors++
            val position = streamingRepository.currentPosition()
            val currentSong = internalQueue.getOrNull(currentIndex)
            Timber.w("Playback error #$consecutiveErrors at ${position}ms: $error")
            recoveryJob?.cancel()
            recoveryJob = viewModelScope.launch {
                when {
                    currentSong == null -> {
                        if (consecutiveErrors <= MAX_CONSECUTIVE_ERRORS) {
                            _uiState.update { it.copy(isBuffering = true, errorMessage = "Playback error. Retrying...") }
                            delay(1000)
                            _uiState.update { it.copy(errorMessage = null) }
                            streamingRepository.recover()
                        } else {
                            fail("Couldn't play \"${_uiState.value.currentTitle}\".", 0L)
                        }
                    }
                    // Connection dropped: retry in place with backoff, keeping the position.
                    isNetworkError && consecutiveErrors <= MAX_NETWORK_RETRIES -> {
                        _uiState.update { it.copy(isBuffering = true, errorMessage = "Connection lost. Reconnecting…") }
                        delay(1000L shl (consecutiveErrors - 1).coerceAtMost(4))
                        _uiState.update { it.copy(errorMessage = null) }
                        streamingRepository.recover()
                    }
                    // Still offline: stop retrying and let the user resume (play retries).
                    isNetworkError -> fail("No internet connection. Tap play to retry.", position)
                    // Link expired or refused (403/410…) or a decode/source error: get a fresh
                    // link and continue from the same position.
                    consecutiveErrors <= MAX_CONSECUTIVE_ERRORS -> {
                        _uiState.update { it.copy(isBuffering = true, errorMessage = null) }
                        urlExtractor.invalidateCache(currentSong.streamSource)
                        delay(500)
                        playCurrent(position, recovery = true)
                    }
                    // Moved here from another device, which plays on: don't start a different song next to it.
                    arriving != null -> fail("Couldn't play \"${currentSong.title}\".", position)
                    // This song genuinely can't be played: say so and move on.
                    hasNextInternal() -> {
                        _uiState.update { it.copy(errorMessage = "Couldn't play \"${currentSong.title}\". Skipping.") }
                        delay(1500)
                        playNextInternal()
                    }
                    else -> fail("Couldn't play \"${currentSong.title}\".", position)
                }
            }
        }

        override fun onPlaybackCompleted() {
            if (stage != Stage.Loaded) return
            when {
                repeatMode == RepeatMode.ONE -> {
                    creditListening(1000L)
                    streamingRepository.seekTo(0)
                    streamingRepository.resume()
                }
                hasNextInternal() -> playNextInternal()
                // Implicitly repeat playlists by default if they are > 1
                internalQueue.size > 1 -> {
                    currentIndex = 0
                    playCurrent()
                }
                internalQueue.isNotEmpty() -> refillAndPlayNext()
                else -> _uiState.update { it.copy(isPlaying = false, positionMs = 0) }
            }
        }
    }

    /** Music that is being moved here from another device; null once it plays, fails or something else is chosen. */
    private class Arrival(val startAt: () -> Long)
    private var arriving: Arrival? = null

    /** This phone's player, as the user's other devices see and control it. */
    private inner class ThisPhone : LocalPlayer {
        private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        private val stream = android.media.AudioManager.STREAM_MUSIC

        private fun isPlayingHere() = stage == Stage.Loaded && streamingRepository.isPlayRequested()

        override fun state(): LinkState? {
            val ui = _uiState.value
            val radio = currentRadioStation
            val song = internalQueue.getOrNull(currentIndex)
            val link = when {
                ui.isRadioStream && radio != null -> radio.toLink()
                // An own audio file's name stays on this phone.
                song == null || song.isOpenedFile -> return null
                else -> song.toLink().copy(url = null, ms = ui.durationMs.takeIf { it > 0 } ?: song.durationMs)
            }
            return LinkState(
                link, if (ui.isRadioStream || song == null) 0 else positionOf(song.id), isPlayingHere(),
                audio.getStreamVolume(stream).toFloat() / audio.getStreamMaxVolume(stream).coerceAtLeast(1),
                if (ui.isRadioStream) "radio" else "song", next = !ui.isRadioStream, previous = !ui.isRadioStream
            )
        }

        override fun handover(): LinkCommand? {
            currentRadioStation?.takeIf { _uiState.value.isRadioStream }?.let {
                return LinkCommand("play", queue = listOf(it.toLink()), playing = isPlayingHere(), type = "radio")
            }
            val song = internalQueue.getOrNull(currentIndex) ?: return null
            return queueCommand(internalQueue, currentIndex, positionOf(song.id))?.copy(playing = isPlayingHere())
        }

        override fun take(command: LinkCommand, startAt: () -> Long) {
            if (command.type != "song") {
                val s = command.queue[command.index.coerceIn(command.queue.indices)]
                startRadio(
                    com.watermelon.domain.model.RadioStation(s.id, s.title, s.url, s.url, null, s.cover, s.artist, null, null, null, 0, 0), Arrival { 0L }
                )
            } else {
                finishCurrentSong()
                _uiState.update { it.copy(playingFrom = null) }
                pendingPlayingFrom = null
                isShuffleOn = false
                val songs = command.queue.map { Song(it.id, it.title, "", it.artist, null, null, it.ms, it.cover, it.url, null, null) }
                internalQueue.clear()
                internalQueue.addAll(songs)
                originalQueue = songs
                currentIndex = command.index.coerceIn(songs.indices)
                playCurrent(command.position, arrival = Arrival(startAt))
            }
            if (!command.playing) this@PlayerViewModel.pause()
        }

        override fun taken(command: LinkCommand): Boolean? = when {
            arriving == null -> false
            stage is Stage.Failed -> false.also { arriving = null }
            stage == Stage.Loaded && (streamingRepository.isPlaying() || !command.playing) -> true.also { arriving = null }
            else -> null
        }

        override fun pause() = this@PlayerViewModel.pause()
        override fun resume() = this@PlayerViewModel.resume()
        override fun next() = playNext()
        override fun previous() = playPrevious()
        override fun seek(ms: Long) = seekTo(ms)
        override fun volume(value: Float) {
            runCatching { audio.setStreamVolume(stream, Math.round(value * audio.getStreamMaxVolume(stream)), 0) }
        }
    }

    /** Up to 100 songs around number [at] (more is too big to send at once); null for an own audio file. */
    private fun queueCommand(songs: List<Song>, at: Int, positionMs: Long): LinkCommand? {
        val current = songs.getOrNull(at)?.takeIf { !it.isOpenedFile } ?: return null
        val before = songs.take(at).filter { !it.isOpenedFile }.takeLast(20)
        val after = songs.drop(at + 1).filter { !it.isOpenedFile }.take(99 - before.size)
        return LinkCommand("play", queue = (before + current + after).map { it.toLink() }, index = before.size, position = positionMs)
    }

    private val deviceLink = cloud.deviceLink(thisDevice(context))

    /** The user's other devices, and the one the music was moved to. */
    val remote = RemoteControl(deviceLink, ThisPhone(), viewModelScope)

    /** The device the mini-player shows: the controlled one, or one that plays while nothing is loaded here. */
    val shownDevice: StateFlow<LinkedDevice?> = combine(
        remote.target, remote.devices, _uiState.map { it.currentSongId.isBlank() && it.currentTitle.isBlank() }.distinctUntilChanged()
    ) { target, all, nothingHere -> target ?: all.firstOrNull { it.state?.playing == true }.takeIf { nothingHere } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val appVisible = MutableStateFlow(false)
    fun setAppVisible(visible: Boolean) { appVisible.value = visible }

    /** Connected to the other devices while the app is open or playing; not all day in the background. */
    private fun keepDevicesLinked() = viewModelScope.launch {
        combine(authRepository.isAuthenticated(), appVisible, _uiState.map { it.isPlaying }) { signedIn, visible, playing -> signedIn to (visible || playing) }
            .distinctUntilChanged()
            .catch { Timber.w(it, "Device link") }
            .collectLatest { (signedIn, inUse) ->
                when {
                    !signedIn -> { deviceLink.stop(); remote.reset() }
                    inUse -> deviceLink.start(viewModelScope)
                    else -> { delay(5 * 60_000L); deviceLink.stop() }
                }
            }
    }

    private val nextCommand: () -> Unit = { playNext() }
    private val previousCommand: () -> Unit = { playPrevious() }

    init {
        streamingRepository.addListener(listener)
        if (!restoreFromPlayer()) restoreSavedSession()
        viewModelScope.launch {
            var previous: Map<String, SongDownloadState> = emptyMap()
            downloadRepository.downloadStates.collect { states ->
                val songId = _uiState.value.currentSongId
                val state = states[songId]
                // Gone from the map = cancelled or deleted: ask what is really on the phone.
                if (state != previous[songId]) {
                    if (state != null) applyDownloadState(songId, state) else refreshDownloadState(songId)
                }
                previous = states
            }
        }
        commandDispatcher.onNext = nextCommand
        commandDispatcher.onPrevious = previousCommand
        loadPlaylists()
        updatePosition()
        // Always run the position updater while the ViewModel is alive; the loop
        // throttles itself when nothing is playing.
        startPositionUpdates()
        keepDevicesLinked()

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
     * Returns false if the engine holds nothing.
     */
    private fun restoreFromPlayer(): Boolean {
        val now = runCatching { streamingRepository.nowPlaying() }.getOrNull() ?: return false
        if (now.title.isBlank() && now.songId == null) return false
        val songId = now.songId
        var playingFrom: String? = null
        if (songId != null) {
            // The rest of the queue is in the saved session, if it was playing this song.
            val session = sessionStore.load()
            val index = session?.let { s -> if (s.current?.id == songId) s.index else s.queue.indexOfFirst { it.id == songId } } ?: -1
            if (session != null && index >= 0) {
                internalQueue.addAll(session.queue)
                currentIndex = index
                playingFrom = session.playingFrom
            } else {
                internalQueue.add(
                    Song(
                        id = songId,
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
                currentIndex = 0
            }
            originalQueue = internalQueue.toList()
            meter.start(internalQueue[currentIndex], streamingRepository.currentPosition(), SystemClock.elapsedRealtime())
        }
        stage = Stage.Loaded
        _uiState.update {
            it.copy(
                currentSongId = songId.orEmpty(),
                isRadioStream = songId == null,
                currentTitle = now.title,
                currentArtist = now.artist,
                artworkUrl = now.artworkUrl,
                isPlaying = streamingRepository.isPlaying(),
                positionMs = streamingRepository.currentPosition(),
                durationMs = streamingRepository.duration(),
                playingFrom = playingFrom
            )
        }
        updateQueueState()
        return true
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
        // The music was moved to another device: what is chosen here plays there.
        if (remote.playThere(startIndex.coerceIn(songs.indices).let { i -> queueCommand(songs, i, if (resume) resumePrefs.getLong(songs[i].id, 0L) else 0L) })) {
            pendingPlayingFrom = null
            return
        }
        finishCurrentSong()
        _uiState.update { it.copy(playingFrom = pendingPlayingFrom) }
        pendingPlayingFrom = null
        originalQueue = songs.toList()
        internalQueue.clear()
        _reasons.value = emptyMap()
        internalQueue.addAll(songs)
        currentIndex = startIndex.coerceIn(0, internalQueue.size - 1)
        val startAtMs = if (resume) resumePrefs.getLong(internalQueue[currentIndex].id, 0L) else 0L
        if (isShuffleOn) {
            shuffleQueue()
        }
        playCurrent(startAtMs)
    }

    /** Plays a live station. It replaces the queue: Next, Download etc. have no song to act on. */
    fun playRadio(station: com.watermelon.domain.model.RadioStation) {
        if (remote.playThere(LinkCommand("play", queue = listOf(station.toLink()), type = "radio"))) return
        startRadio(station)
    }

    private fun startRadio(station: com.watermelon.domain.model.RadioStation, arrival: Arrival? = null) {
        arriving = arrival
        finishCurrentSong()
        pendingPlayingFrom = null
        internalQueue.clear()
        originalQueue = emptyList()
        currentIndex = -1
        startLoading(0L)
        lyricsJob?.cancel()
        prefetchJob?.cancel()
        insightsJob?.cancel()
        insightsSongId = null
        consecutiveErrors = 0
        currentRadioStation = station
        val title = station.name ?: "Unknown Station"
        _uiState.update {
            it.copy(
                currentTitle = title,
                currentArtist = station.country.orEmpty(),
                artworkUrl = station.favicon.orEmpty(),
                currentSongId = "",
                isRadioStream = true,
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                playingFrom = null,
                positionMs = 0L,
                durationMs = 0L,
                artist = null,
                lyrics = null,
                isLyricsLoading = false,
                isDownloading = false,
                isDownloaded = false
            )
        }
        updateQueueState()
        playJob = viewModelScope.launch {
            launch { showRadioFavorite(station) }
            open(station.url.orEmpty(), title, station.country.orEmpty(), station.favicon.orEmpty(), song = null)
        }
    }

    private suspend fun showRadioFavorite(station: com.watermelon.domain.model.RadioStation) {
        fun key(s: com.watermelon.domain.model.RadioStation) = s.stationuuid ?: "${s.name}_${s.url}"
        val favs = attempt { radioStationRepository.getFavoriteStations().first() }.orEmpty()
        if (currentRadioStation === station) _uiState.update { it.copy(isFavorite = favs.any { f -> key(f) == key(station) }) }
    }

    /** [block]'s result, or null if it failed. Unlike runCatching it lets a cancelled job stop. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Player step failed")
        null
    }

    /** Saves the position and the unsaved listening time of the song that is about to be replaced. */
    private fun finishCurrentSong() {
        if (stage == Stage.Loaded) {
            saveResumePosition()
            creditListening(1000L)
        }
        meter.stop()
    }

    /** From here until [open] succeeds the engine is silent: the old song never plays under the new title. */
    private fun startLoading(startAtMs: Long) {
        playJob?.cancel()
        recoveryJob?.cancel()
        refillJob?.cancel()
        stage = Stage.Loading(startAtMs)
        wantsToPlay = true
        streamingRepository.pause()
    }

    private fun fail(message: String, startAtMs: Long) {
        stage = Stage.Failed(startAtMs)
        consecutiveErrors = 0
        streamingRepository.pause()
        _uiState.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = message) }
    }

    private val Song.streamSource: String
        get() = audioUrl?.takeIf { it.isNotBlank() } ?: "https://www.youtube.com/watch?v=$id"

    /** The downloaded file if there is one, else the online address. */
    private suspend fun sourceFor(song: Song): String {
        val path = attempt { downloadRepository.getDownloadPath(song.id) } ?: return song.streamSource
        return when {
            path.startsWith("content://") -> path
            File(path).exists() -> android.net.Uri.fromFile(File(path)).toString()
            else -> song.streamSource
        }
    }

    /** Finds the playable address for [sourceUrl] and hands it to the engine. Runs inside [playJob]. */
    private suspend fun open(sourceUrl: String, title: String, artist: String, artwork: String, song: Song?) {
        fun startAt() = (stage as? Stage.Loading)?.startAtMs ?: 0L
        try {
            val isLocal = sourceUrl.startsWith("content://") || sourceUrl.startsWith("file:") || sourceUrl.startsWith("/")
            val playUrl = if (isLocal) {
                // Normalize local-file inputs to a canonical URI that ExoPlayer's
                // DefaultDataSource can read for seeking. content:// URIs are passed
                // through as-is so the system content resolver handles them.
                when {
                    sourceUrl.startsWith("/") -> android.net.Uri.fromFile(File(sourceUrl)).toString()
                    sourceUrl.startsWith("file:/") && !sourceUrl.startsWith("file://") -> "file:///" + sourceUrl.substringAfter("file:/")
                    else -> sourceUrl
                }
            } else {
                val found = urlExtractor.extractAudioUrl(sourceUrl)
                // Another song may have been chosen while this one's link was being found.
                currentCoroutineContext().ensureActive()
                found.getOrThrow().replace(Regex("[?&]range=[^&]*"), "").replace(Regex("[?&]$"), "")
            }
            // Songs without a cover (e.g. from a playlist file) use the matched video's thumbnail.
            val cover = artwork.ifBlank {
                if (isLocal) "" else urlExtractor.videoIdFor(sourceUrl)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty()
            }
            currentCoroutineContext().ensureActive()
            var playing = song
            if (song != null && cover.isNotBlank() && song.coverUrl.isNullOrBlank()) {
                // Keep it on the queued song too, so history and Continue Listening show it.
                playing = song.copy(coverUrl = cover)
                val i = internalQueue.indexOfFirst { it.id == song.id && it.coverUrl.isNullOrBlank() }
                if (i >= 0) internalQueue[i] = internalQueue[i].copy(coverUrl = cover)
            }
            val startAtMs = arriving?.startAt?.invoke() ?: startAt()
            stage = Stage.Loaded
            _uiState.update { it.copy(artworkUrl = cover) }
            streamingRepository.play(
                playUrl, title, artist, cover,
                cacheKey = song?.id?.takeIf { it.isNotBlank() },
                sourceUrl = sourceUrl,
                startPositionMs = startAtMs,
                playWhenReady = wantsToPlay
            )
            if (playing != null) meter.start(playing, startAtMs, SystemClock.elapsedRealtime())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Couldn't open \"$title\"")
            fail("Something went wrong. Please try again.", startAt())
        }
    }

    /**
     * Loads the queue's current song and plays it from [startAtMs]. [recovery] = the same play goes
     * on after an error: it isn't a new play in the history, and errors keep counting so a song
     * that keeps failing is eventually skipped.
     */
    private fun playCurrent(startAtMs: Long = 0L, recovery: Boolean = false, arrival: Arrival? = null) {
        val song = internalQueue.getOrNull(currentIndex) ?: return
        if (!recovery) arriving = arrival
        if (recovery) creditListening(1000L) else finishCurrentSong()
        startLoading(startAtMs)
        currentRadioStation = null
        val isNewSong = _uiState.value.currentSongId != song.id
        if (!recovery) {
            consecutiveErrors = 0
            recordHistory(song, 0L)
        }
        if (insightsSongId != song.id) {
            insightsJob?.cancel()
            insightsSongId = null
        }
        // Show the new song's details right away, before its stream URL is ready, so the
        // previous song's title/artist/artwork never linger next to the new song.
        _uiState.update {
            it.copy(
                currentTitle = song.title,
                currentArtist = song.artistName,
                artworkUrl = song.coverUrl.orEmpty(),
                currentSongId = song.id,
                isRadioStream = false,
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                positionMs = startAtMs,
                durationMs = song.durationMs.coerceAtLeast(0L),
                artist = if (isNewSong) null else it.artist,
                isDownloading = if (isNewSong) false else it.isDownloading,
                isDownloaded = if (isNewSong) false else it.isDownloaded
            )
        }
        updateQueueState()
        refreshDownloadState(song.id)
        if (isNewSong || _uiState.value.lyrics == null) fetchLyrics(song)
        playJob = viewModelScope.launch {
            launch {
                val favorites = attempt { userActionsRepository.getFavorites().first() }.orEmpty()
                _uiState.update { it.copy(isFavorite = favorites.any { f -> f.id == song.id }) }
            }
            if (!recovery) prefetchNextSongUrl()
            open(sourceFor(song), song.title, song.artistName, song.coverUrl.orEmpty(), song)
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
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _uiState.update { it.copy(lyrics = null, isLyricsLoading = true) }
            val lyrics = lyricsRepository.getLyrics(song.artistName, song.title).getOrNull()
            // Late lyrics must not land on the next song.
            ensureActive()
            _uiState.update { it.copy(lyrics = lyrics, isLyricsLoading = false) }
        }
    }

    fun retryCurrent() {
        val station = currentRadioStation
        when {
            station != null -> playRadio(station)
            currentIndex in internalQueue.indices -> playCurrent(positionOf(internalQueue[currentIndex].id))
            // Radio that was already playing when the app was reopened.
            stage is Stage.Failed && streamingRepository.recover() -> {
                stage = Stage.Loaded
                _uiState.update { it.copy(errorMessage = null) }
            }
        }
    }

    fun togglePlayPause() {
        val active = when (stage) {
            is Stage.Loading -> wantsToPlay
            Stage.Loaded -> streamingRepository.isPlayRequested()
            else -> false
        }
        if (active) pause() else resume()
    }

    fun resume() {
        when (val s = stage) {
            Stage.Empty -> Unit
            is Stage.Restored -> playCurrent(s.startAtMs)
            is Stage.Failed -> retryCurrent()
            is Stage.Loading -> {
                wantsToPlay = true
                _uiState.update { it.copy(isBuffering = true) }
            }
            Stage.Loaded -> {
                recoveryJob?.cancel()
                refillJob?.cancel()
                _uiState.update { it.copy(errorMessage = null) }
                streamingRepository.resume()
            }
        }
    }

    /** Also stops a song that is still loading or waiting for the connection. */
    fun pause() {
        when (stage) {
            is Stage.Loading -> {
                wantsToPlay = false
                _uiState.update { it.copy(isBuffering = false) }
            }
            Stage.Loaded -> {
                if (recoveryJob?.isActive == true || refillJob?.isActive == true) {
                    recoveryJob?.cancel()
                    refillJob?.cancel()
                    _uiState.update { it.copy(isBuffering = false, errorMessage = null) }
                }
                streamingRepository.pause()
            }
            else -> Unit
        }
    }

    fun playNext() {
        if (hasNextInternal()) playNextInternal() else refillAndPlayNext()
    }

    fun playPrevious() {
        if (currentIndex > 0) {
            currentIndex--
            playCurrent()
        } else if (internalQueue.isNotEmpty()) {
            seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        val duration = _uiState.value.durationMs
        val clamped = if (duration > 0) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        _uiState.update { it.copy(positionMs = clamped) }
        when (stage) {
            // Not in the engine yet: it will start there.
            is Stage.Restored -> stage = Stage.Restored(clamped)
            is Stage.Loading -> stage = Stage.Loading(clamped)
            is Stage.Failed -> stage = Stage.Failed(clamped)
            Stage.Loaded -> {
                creditListening(1000L)
                _skipPositionUpdatesUntil.value = System.currentTimeMillis() + 500
                streamingRepository.seekTo(clamped)
                meter.seekedTo(clamped, SystemClock.elapsedRealtime())
            }
            Stage.Empty -> Unit
        }
    }

    private fun updatePosition() {
        if (stage != Stage.Loaded) return
        if (System.currentTimeMillis() < _skipPositionUpdatesUntil.value) return
        val pos = streamingRepository.currentPosition().coerceAtLeast(0L)
        val dur = streamingRepository.duration()
        _uiState.update {
            it.copy(
                positionMs = pos,
                durationMs = if (dur > 0) dur else it.durationMs
            )
        }
        if (streamingRepository.isPlaying()) creditListening(10_000L)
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
            currentIndex = internalQueue.indexOfFirst { it.id == currentSong?.id }.coerceAtLeast(if (internalQueue.isEmpty()) -1 else 0)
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
        if (currentIndex < internalQueue.size - 1) {
            currentIndex++
            playCurrent()
        } else if (repeatMode == RepeatMode.ALL && internalQueue.isNotEmpty()) {
            currentIndex = 0
            playCurrent()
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
        attempt {
            val excludeIds = internalQueue.map { it.id }.toSet()
            // Ranked across all sources at once (takes a few seconds; the song keeps playing).
            val picks = autoplayEngine.buildUpNext(currentSong, excludeIds, 10 - remaining)
            val batch = picks.map { it.song }.toMutableList()
            // Top up one by one only if the ranked pass came back short.
            repeat(10 - remaining - batch.size) {
                autoplayEngine.findNextSong(currentSong, excludeIds + batch.map { it.id })?.let { batch.add(it) }
            }
            if (batch.isNotEmpty() && internalQueue.getOrNull(currentIndex)?.id == currentSong.id) {
                _reasons.update { known -> known + picks.filter { it.reason.isNotBlank() }.associate { it.song.id to it.reason } }
                appendToQueue(batch)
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
        currentIndex = if (internalQueue.isEmpty()) -1 else 0
    }

    private fun updateQueueState() {
        _queue.value = internalQueue.toList()
        _uiState.update {
            it.copy(
                hasNext = hasNextInternal(),
                hasPrevious = currentIndex > 0,
                isShuffleOn = isShuffleOn,
                repeatMode = repeatMode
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

    /** At the end of the queue: finds one more song and plays it. One search at a time. */
    private fun refillAndPlayNext() {
        if (refillJob?.isActive == true) return
        val lastSong = internalQueue.getOrNull(currentIndex) ?: return
        _uiState.update { it.copy(isBuffering = true) }
        refillJob = viewModelScope.launch {
            // AutoplayRepositoryImpl maintains an internal batch cache.
            // Calling findNextSong refills the cache automatically when it drops below 10 songs.
            val nextSong = attempt { autoplayEngine.findNextSong(lastSong, internalQueue.map { it.id }.toSet()) }
            ensureActive()
            // The queue may have been topped up meanwhile.
            if (currentIndex >= internalQueue.size - 1 && nextSong != null) appendToQueue(listOf(nextSong))
            if (currentIndex < internalQueue.size - 1) playNextInternal()
            else _uiState.update { it.copy(isBuffering = false) }
        }
    }

    /** Autoplay songs go to the end of both orders, so turning shuffle off still restores the original. */
    private fun appendToQueue(songs: List<Song>) {
        internalQueue.addAll(songs)
        originalQueue = originalQueue + songs
        updateQueueState()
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
                pause()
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
        listOf(playJob, recoveryJob, refillJob, lyricsJob, prefetchJob, insightsJob, sleepTimerJob).forEach { it?.cancel() }
        stage = Stage.Empty
        arriving = null
        meter.stop()
        runCatching { streamingRepository.stop() }
        internalQueue.clear()
        originalQueue = emptyList()
        currentIndex = -1
        consecutiveErrors = 0
        insightsSongId = null
        lastPlayingPosition = null
        pendingPlayingFrom = null
        currentRadioStation = null
        _sleepTimerRemainingSeconds.value = null
        _uiState.update { PlayerUiState(isPremium = it.isPremium) }
        updateQueueState()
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
        deviceLink.stop()
        stopPositionUpdates()
        streamingRepository.removeListener(listener)
        // onQueueStateChanged belongs to PlaybackService, which outlives this screen. The commands
        // are only removed if a newer ViewModel hasn't taken over.
        if (commandDispatcher.onNext === nextCommand) {
            commandDispatcher.onNext = null
            commandDispatcher.onPrevious = null
            commandDispatcher.hasNext = false
            commandDispatcher.hasPrevious = false
        }
    }
}
