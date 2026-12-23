package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.remote.radio.RadioBrowserApi
import com.watermelon.data.remote.radio.RadioStationDto
import com.watermelon.data.remote.radio.toDomain
import com.watermelon.domain.model.RadioCountry
import com.watermelon.domain.model.RadioStation
import com.watermelon.domain.repository.RadioStationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject

enum class RadioSection(val label: String) {
    GLOBAL("Global"),
    COUNTRIES("Countries"),
    FAVORITES("Favorites"),
    RECENT("Recent")
}

/** Quick genre filters on the Global section (radio-browser tags). */
val radioGenres = listOf(
    "bollywood" to "Bollywood",
    "pop" to "Pop",
    "lofi" to "Lo-fi",
    "hits" to "Hits",
    "rock" to "Rock",
    "news" to "News",
    "jazz" to "Jazz",
    "classical" to "Classical",
    "electronic" to "EDM",
    "devotional" to "Devotional"
)

data class RadioUiState(
    val section: RadioSection = RadioSection.GLOBAL,
    val isLoading: Boolean = true,
    val error: String? = null,

    // Global
    val trending: List<RadioStation> = emptyList(),
    val topVoted: List<RadioStation> = emptyList(),
    /** Language from Settings (radio-browser name), null = all languages. */
    val languageLabel: String? = "English",
    val selectedGenre: String? = null,
    val genreStations: List<RadioStation> = emptyList(),
    val isGenreLoading: Boolean = false,

    // Countries
    val homeCountry: RadioCountry? = null,
    val countries: List<RadioCountry> = emptyList(),
    val selectedCountry: RadioCountry? = null,
    val countryStations: List<RadioStation> = emptyList(),
    val isCountryLoading: Boolean = false,

    // Search (always available at the top)
    val searchQuery: String = "",
    val searchResults: List<RadioStation> = emptyList(),
    val isSearching: Boolean = false,

    // Saved on the device and synced to the radio_favorites table
    val favoriteStations: List<RadioStation> = emptyList(),
    val recentStations: List<RadioStation> = emptyList()
) {
    val favoriteKeys: Set<String> = favoriteStations.map { it.key }.toSet()
}

/** Stable identity for a station (some have no uuid). */
val RadioStation.key: String get() = stationuuid ?: "${name}_${url}"

@HiltViewModel
class RadioViewModel @Inject constructor(
    private val api: RadioBrowserApi,
    private val radioStationRepository: RadioStationRepository,
    private val languageSettings: com.watermelon.data.settings.LanguageSettings
) : ViewModel() {

    /** radio-browser language filter from Settings (English by default); null = every language. */
    private val language: String? get() = languageSettings.contentLanguage.value.radioKey

    private val _uiState = MutableStateFlow(RadioUiState())
    val uiState: StateFlow<RadioUiState> = _uiState.asStateFlow()

    private var globalJob: Job? = null
    private var searchJob: Job? = null
    private var genreJob: Job? = null
    private var countryJob: Job? = null

    init {
        // Reload the lists whenever the language changes in Settings (and once at start).
        viewModelScope.launch {
            languageSettings.contentLanguage.collect { lang ->
                _uiState.update { it.copy(languageLabel = lang.radioKey?.let { lang.label }) }
                loadGlobal()
                _uiState.value.selectedGenre?.let { reloadGenre(it) }
            }
        }
        loadCountries()
        observeLocalStations()
    }

    private fun observeLocalStations() {
        viewModelScope.launch {
            radioStationRepository.getFavoriteStations().collect { favs -> _uiState.update { it.copy(favoriteStations = favs) } }
        }
        viewModelScope.launch {
            radioStationRepository.getRecentStations().collect { recent -> _uiState.update { it.copy(recentStations = recent) } }
        }
    }

    fun loadGlobal() {
        // A slower answer for the previous language must not replace this one.
        globalJob?.cancel()
        globalJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val loaded = runCatching { kotlinx.coroutines.coroutineScope {
                val lang = language
                val trending = async {
                    if (lang == null) api.getTrending(limit = 20).playable()
                    else api.searchStations(language = lang, order = "clickcount", limit = 20).playable()
                        .ifEmpty { api.getTrending(limit = 20).playable() }
                }
                val top = async {
                    if (lang == null) api.getTopVoted(limit = 40).playable()
                    else api.searchStations(language = lang, order = "votes", limit = 40).playable()
                        .ifEmpty { api.getTopVoted(limit = 40).playable() }
                }
                trending.await() to top.await()
            } }
            ensureActive()
            loaded.onSuccess { (trending, top) ->
                _uiState.update { it.copy(trending = trending, topVoted = top, isLoading = false) }
            }.onFailure { e ->
                Timber.e(e, "Radio global load failed")
                _uiState.update { it.copy(isLoading = false, error = "Couldn't reach the radio directory. Check your connection.") }
            }
        }
    }

    private fun loadCountries() {
        viewModelScope.launch {
            runCatching { api.getCountries() }
                .onSuccess { dtos ->
                    val countries = dtos.filter { it.name.isNotBlank() && it.stationcount > 0 }
                        .map { it.toDomain() }
                        .sortedByDescending { it.stationcount }
                    val home = countries.firstOrNull { it.code == Locale.getDefault().country.uppercase() }
                    _uiState.update { it.copy(countries = countries, homeCountry = home) }
                }
                .onFailure { Timber.e(it, "Radio countries load failed") }
        }
    }

    /** Stations for a genre in the chosen language; falls back to every language if none. */
    private suspend fun genreStations(tag: String): List<RadioStation> {
        val lang = language
        val inLanguage = if (lang != null) api.searchStations(tag = tag, language = lang, limit = 60).playable() else emptyList()
        return inLanguage.ifEmpty { api.searchStations(tag = tag, limit = 60).playable() }
    }

    private fun reloadGenre(tag: String) {
        genreJob?.cancel()
        _uiState.update { it.copy(genreStations = emptyList(), isGenreLoading = true) }
        genreJob = viewModelScope.launch {
            val stations = runCatching { genreStations(tag) }.getOrDefault(emptyList())
            ensureActive() // cancelled: a newer choice owns the list and the spinner
            _uiState.update { it.copy(genreStations = stations, isGenreLoading = false) }
        }
    }

    fun selectSection(section: RadioSection) {
        _uiState.update { it.copy(section = section) }
    }

    fun selectGenre(tag: String?) {
        genreJob?.cancel()
        if (tag == null || tag == _uiState.value.selectedGenre) {
            _uiState.update { it.copy(selectedGenre = null, genreStations = emptyList(), isGenreLoading = false) }
            return
        }
        _uiState.update { it.copy(selectedGenre = tag, genreStations = emptyList(), isGenreLoading = true) }
        genreJob = viewModelScope.launch {
            val stations = runCatching { genreStations(tag) }
                .onFailure { Timber.e(it, "Radio genre $tag failed") }
                .getOrDefault(emptyList())
            ensureActive()
            _uiState.update { it.copy(genreStations = stations, isGenreLoading = false) }
        }
    }

    fun selectCountry(country: RadioCountry?) {
        countryJob?.cancel()
        if (country == null) {
            _uiState.update { it.copy(selectedCountry = null, countryStations = emptyList(), isCountryLoading = false) }
            return
        }
        _uiState.update { it.copy(selectedCountry = country, countryStations = emptyList(), isCountryLoading = true) }
        countryJob = viewModelScope.launch {
            val stations = runCatching {
                if (country.code.isNotBlank()) api.searchStations(countryCode = country.code, limit = 100)
                else api.searchStations(country = country.name, limit = 100)
            }.map { it.playable() }
                .onFailure { Timber.e(it, "Radio country ${country.name} failed") }
                .getOrDefault(emptyList())
            ensureActive()
            _uiState.update { it.copy(countryStations = stations, isCountryLoading = false) }
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(350) // debounce typing
            _uiState.update { it.copy(isSearching = true) }
            val results = runCatching { api.searchStations(name = query.trim(), limit = 50).playable() }
                .onFailure { Timber.e(it, "Radio search failed") }
                .getOrDefault(emptyList())
            ensureActive()
            _uiState.update { it.copy(searchResults = results, isSearching = false) }
        }
    }

    fun toggleFavorite(station: RadioStation) {
        viewModelScope.launch {
            if (station.key in _uiState.value.favoriteKeys) radioStationRepository.removeFavorite(station.key)
            else radioStationRepository.addFavorite(station)
        }
    }

    fun recordRecentlyPlayed(station: RadioStation) {
        viewModelScope.launch { radioStationRepository.recordRecentlyPlayed(station) }
    }

    /** Drop stations without a stream and duplicates (the directory lists some twice). */
    private fun List<RadioStationDto>.playable(): List<RadioStation> =
        filter { !it.url.isNullOrBlank() && !it.name.isNullOrBlank() }
            .distinctBy { it.stationuuid ?: it.url }
            .map { it.toDomain() }
}
