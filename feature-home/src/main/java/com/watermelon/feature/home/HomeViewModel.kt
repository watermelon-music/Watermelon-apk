package com.watermelon.feature.home

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.remote.watermelon.WatermelonRepository
import com.watermelon.domain.model.Artist
import com.watermelon.domain.model.Broadcast
import com.watermelon.domain.model.CommunityPlaylist
import com.watermelon.domain.model.User
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.DailyMix
import com.watermelon.domain.repository.DailyMixRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import com.watermelon.domain.repository.PlaylistRepository
import com.watermelon.domain.repository.UserActionsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val musicCatalogRepository: MusicCatalogRepository,
    private val userActionsRepository: UserActionsRepository,
    private val playlistRepository: PlaylistRepository,
    private val artistRepository: ArtistRepository,
    private val watermelonRepository: WatermelonRepository,
    private val authRepository: AuthRepository,
    private val dailyMixRepository: DailyMixRepository,
    private val languageSettings: com.watermelon.data.settings.LanguageSettings,
    private val artistTaste: com.watermelon.data.listening.ArtistTasteRepository,
    private val appInbox: com.watermelon.data.inbox.AppInbox,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _showAddToPlaylistSheet = MutableStateFlow(false)
    val showAddToPlaylistSheet: StateFlow<Boolean> = _showAddToPlaylistSheet.asStateFlow()

    private val _selectedSong = MutableStateFlow<Song?>(null)
    val selectedSong: StateFlow<Song?> = _selectedSong.asStateFlow()

    private val _addToPlaylistMessage = MutableStateFlow<String?>(null)
    val addToPlaylistMessage: StateFlow<String?> = _addToPlaylistMessage.asStateFlow()

    private val _user = MutableStateFlow<User?>(null)
    val user: StateFlow<User?> = _user.asStateFlow()

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("watermelon_home_state", Context.MODE_PRIVATE)

    /** The rows being loaded; a refresh replaces them instead of adding a second set. */
    private val homeJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var broadcastsJob: kotlinx.coroutines.Job? = null
    private var languageJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch { appInbox.homeRefresh.collect { refresh() } }
        warmUpBackend()
        observeRecentlyPlayed()
        observeFavorites()
        observeDailyMix()
        loadArtistTaste()
        loadHomeData()
        loadUser()
        loadPlaylists()
        loadBroadcasts()
        scheduleDailyTrendingRefresh()
    }

    private fun observeRecentlyPlayed() {
        userActionsRepository.getRecentlyPlayed()
            .catch { emit(emptyList()) }
            .onEach { recent -> _uiState.update { it.copy(recentlyPlayed = recent) } }
            .launchIn(viewModelScope)
    }

    /** "Your favourite artists" + "More like X": yesterday's copy first, then today's (built on the phone). */
    private fun loadArtistTaste() {
        viewModelScope.launch {
            artistTaste.cached()?.let { t -> _uiState.update { it.copy(favouriteArtists = t.favourites, moreLikes = t.moreLikes) } }
            kotlinx.coroutines.delay(2500) // let the main rows load first
            artistTaste.today()?.let { t -> _uiState.update { it.copy(favouriteArtists = t.favourites, moreLikes = t.moreLikes) } }
        }
    }

    private fun observeDailyMix() {
        dailyMixRepository.dailyMix
            .onEach { mix -> _uiState.update { it.copy(dailyMix = mix) } }
            .launchIn(viewModelScope)
    }

    private fun observeFavorites() {
        userActionsRepository.getFavorites()
            .catch { emit(emptyList()) }
            .onEach { fav -> _uiState.update { it.copy(favorites = fav) } }
            .launchIn(viewModelScope)
    }

    private fun loadPlaylists() {
        playlistRepository.getUserPlaylists()
            .catch { /* silently ignore */ }
            .onEach { _playlists.value = it }
            .launchIn(viewModelScope)
    }

    fun onAddToPlaylistClick(song: Song) {
        _selectedSong.value = song
        _showAddToPlaylistSheet.value = true
    }

    fun onDismissAddToPlaylist() {
        _showAddToPlaylistSheet.value = false
        _selectedSong.value = null
    }

    fun onPlaylistSelected(playlistId: String) {
        val song = _selectedSong.value ?: return
        viewModelScope.launch {
            val result = playlistRepository.addSongToPlaylist(playlistId, song)
            _addToPlaylistMessage.value = if (result.isSuccess) {
                "Added to playlist"
            } else {
                result.exceptionOrNull()?.message ?: "Failed to add song"
            }
            _showAddToPlaylistSheet.value = false
            _selectedSong.value = null
        }
    }

    /** Makes a new playlist named [name] holding the song being added (5 created + Blends max). */
    fun createPlaylistWithSelectedSong(name: String) {
        val song = _selectedSong.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val created = _playlists.value.count { it.source.countsTowardLimit && !it.isSharedWithMe }
        if (created >= com.watermelon.domain.model.PlaylistSource.CREATED_LIMIT) {
            _addToPlaylistMessage.value = "You can create up to ${com.watermelon.domain.model.PlaylistSource.CREATED_LIMIT} playlists. Imports are unlimited."
            return
        }
        viewModelScope.launch {
            val result = playlistRepository.createPlaylist(trimmed, null, coverUrl = song.coverUrl)
                .mapCatching { playlist -> playlistRepository.addSongToPlaylist(playlist.id, song).getOrThrow(); playlist }
            _addToPlaylistMessage.value = result.fold(
                onSuccess = { "Added to new playlist \"${it.name}\"" },
                onFailure = { it.message ?: "Couldn't create the playlist" }
            )
            _showAddToPlaylistSheet.value = false
            _selectedSong.value = null
        }
    }

    fun clearAddToPlaylistMessage() {
        _addToPlaylistMessage.value = null
    }

    private fun warmUpBackend() {
        viewModelScope.launch {
            runCatching { watermelonRepository.ping() }
        }
    }

    private fun loadBroadcasts() {
        broadcastsJob?.cancel()
        broadcastsJob = musicCatalogRepository.getActiveBroadcasts()
            .catch { emit(emptyList()) }
            .onEach { broadcasts ->
                _uiState.update { it.copy(broadcasts = broadcasts) }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Schedules a refresh of all home sections every day at 5:30 AM IST.
     */
    private fun scheduleDailyTrendingRefresh() {
        viewModelScope.launch {
            val ist = TimeZone.getTimeZone("Asia/Kolkata")
            while (true) {
                val now = Calendar.getInstance(ist)
                val next = Calendar.getInstance(ist).apply {
                    set(Calendar.HOUR_OF_DAY, 5)
                    set(Calendar.MINUTE, 30)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
                }
                val delayMs = next.timeInMillis - now.timeInMillis
                delay(delayMs)
                // Full daily refresh
                loadHomeData()
                loadBroadcasts()
            }
        }
    }

    private fun loadHomeData() {
        homeJobs.forEach { it.cancel() }
        homeJobs.clear()
        _uiState.update { it.copy(isLoading = true) }

        homeJobs += musicCatalogRepository.getTrendingMusic()
            .catch { emit(emptyList()) }
            .onEach { songs ->
                _uiState.update { it.copy(trendingMusic = songs, isLoading = false) }
            }
            .launchIn(viewModelScope)

        val genres = listOf(
            "bollywood"  to { songs: List<Song> -> _uiState.update { it.copy(bollywood = songs.take(7)) } },
            "hollywood"  to { songs: List<Song> -> _uiState.update { it.copy(hollywood = songs.take(7)) } },
            "pop"        to { songs: List<Song> -> _uiState.update { it.copy(pop = songs.take(7)) } },
            "rock"       to { songs: List<Song> -> _uiState.update { it.copy(rock = songs.take(7)) } },
            "jazz"       to { songs: List<Song> -> _uiState.update { it.copy(jazz = songs.take(7)) } },
            "classical"  to { songs: List<Song> -> _uiState.update { it.copy(classical = songs.take(7)) } },
            "hiphop"     to { songs: List<Song> -> _uiState.update { it.copy(hiphop = songs.take(7)) } },
            "electronic" to { songs: List<Song> -> _uiState.update { it.copy(electronic = songs.take(7)) } }
        )

        observeLanguage()

        for ((genre, updateState) in genres) {
            homeJobs += musicCatalogRepository.getSongsByGenre(genre)
                .catch { emit(emptyList()) }
                .onEach { songs -> updateState(songs) }
                .launchIn(viewModelScope)
        }
    }

    /** Orders rows by the language from Settings (English first by default) and loads its own row. */
    private fun observeLanguage() {
        languageJob?.cancel()
        languageJob = viewModelScope.launch {
            languageSettings.contentLanguage.collectLatest { lang ->
                _uiState.update { it.copy(language = lang, languageRow = emptyList()) }
                val query = lang.homeQuery ?: return@collectLatest
                musicCatalogRepository.search(query)
                    .catch { emit(emptyList()) }
                    .collect { songs -> _uiState.update { s -> if (s.language == lang) s.copy(languageRow = songs.take(10)) else s } }
            }
        }
    }

    /** Manually refresh all home data. */
    fun refresh() {
        loadHomeData()
        loadBroadcasts()
    }

    private fun loadUser() {
        authRepository.getCurrentUser()
            .onEach { user ->
                _user.value = user
                val premium = user?.plan != null && user.plan != com.watermelon.domain.model.SubscriptionPlan.FREE
                _uiState.update { it.copy(isPremium = premium) }
            }
            .catch { _user.value = null }
            .launchIn(viewModelScope)
    }

    private fun loadCommunityPlaylists() {
        viewModelScope.launch {
            playlistRepository.getCommunityPlaylists()
                .onSuccess { playlists ->
                    _uiState.update { it.copy(communityPlaylists = playlists) }
                }
                .onFailure {
                    Timber.e(it, "loadCommunityPlaylists failed")
                    _uiState.update { s -> s.copy(communityPlaylists = emptyList()) }
                }
        }
    }

    private fun loadTrendingArtists() {
        viewModelScope.launch {
            artistRepository.getTrendingArtists()
                .onSuccess { artists ->
                    _uiState.update { it.copy(trendingArtists = artists.take(15)) }
                }
                .onFailure { Timber.e(it, "loadTrendingArtists failed") }
        }
    }

    private fun loadFeaturedArtists() {
        viewModelScope.launch {
            artistRepository.getFeaturedArtists()
                .onSuccess { artists ->
                    _uiState.update { it.copy(featuredArtists = artists.take(15)) }
                }
                .onFailure { Timber.e(it, "loadFeaturedArtists failed") }
        }
    }

    fun likeCommunityPlaylist(playlistId: String) {
        viewModelScope.launch {
            playlistRepository.likeCommunityPlaylist(playlistId)
                .onSuccess { loadCommunityPlaylists() }
                .onFailure { Timber.e(it, "likeCommunityPlaylist failed") }
        }
    }

    private val _openPlaylistDetail = MutableStateFlow<String?>(null)
    val openPlaylistDetail: StateFlow<String?> = _openPlaylistDetail.asStateFlow()

    private val _youtubeSongsToPlay = MutableStateFlow<List<Song>?>(null)
    val youtubeSongsToPlay: StateFlow<List<Song>?> = _youtubeSongsToPlay.asStateFlow()

    fun playYouTubePlaylist(playlist: CommunityPlaylist) {
        viewModelScope.launch {
            if (playlist.id.startsWith("ytpl_")) {
                val url = playlist.id.removePrefix("ytpl_")
                playlistRepository.fetchPlaylistSongs(url)
                    .onSuccess { songs -> _youtubeSongsToPlay.value = songs }
                    .onFailure { _addToPlaylistMessage.value = "Failed to load playlist songs" }
            }
        }
    }

    fun clearYoutubeSongsToPlay() {
        _youtubeSongsToPlay.value = null
    }

    fun openPlaylist(playlist: CommunityPlaylist) {
        viewModelScope.launch {
            if (playlist.id.startsWith("ytpl_")) {
                playlistRepository.saveCommunityPlaylist(playlist)
                    .onSuccess { saved ->
                        _openPlaylistDetail.value = saved.id
                        _addToPlaylistMessage.value = "Saved " + playlist.name + " to your library"
                    }
                    .onFailure {
                        _addToPlaylistMessage.value = "Failed to open playlist"
                    }
            } else {
                _openPlaylistDetail.value = playlist.id
            }
        }
    }

    fun clearOpenPlaylistDetail() {
        _openPlaylistDetail.value = null
    }

    fun saveCommunityPlaylist(playlist: CommunityPlaylist) {
        viewModelScope.launch {
            playlistRepository.saveCommunityPlaylist(playlist)
                .onSuccess {
                    _addToPlaylistMessage.value = "Saved " + playlist.name + " to your library"
                    loadCommunityPlaylists()
                }
                .onFailure { error ->
                    _addToPlaylistMessage.value = error.localizedMessage ?: "Failed to save playlist"
                }
        }
    }
}

data class HomeUiState(
    val welcomeMessage: String = "Welcome back",
    val recentlyPlayed: List<Song> = emptyList(),
    val dailyMix: DailyMix? = null,
    val favouriteArtists: List<com.watermelon.data.listening.TasteArtist> = emptyList(),
    val moreLikes: List<com.watermelon.data.listening.MoreLike> = emptyList(),
    val favorites: List<Song> = emptyList(),
    val trendingMusic: List<Song> = emptyList(),
    val bollywood: List<Song> = emptyList(),
    val language: com.watermelon.domain.model.ContentLanguage = com.watermelon.domain.model.ContentLanguage.ENGLISH,
    val languageRow: List<Song> = emptyList(),
    val hollywood: List<Song> = emptyList(),
    val pop: List<Song> = emptyList(),
    val rock: List<Song> = emptyList(),
    val jazz: List<Song> = emptyList(),
    val classical: List<Song> = emptyList(),
    val hiphop: List<Song> = emptyList(),
    val electronic: List<Song> = emptyList(),
    val communityPlaylists: List<CommunityPlaylist> = emptyList(),
    val trendingArtists: List<Artist> = emptyList(),
    val featuredArtists: List<Artist> = emptyList(),
    val broadcasts: List<Broadcast> = emptyList(),
    val isLoading: Boolean = false,
    val isPremium: Boolean = false,
    val adUnitId: String = "ca-app-pub-2012618948788123/8054753408"
)
