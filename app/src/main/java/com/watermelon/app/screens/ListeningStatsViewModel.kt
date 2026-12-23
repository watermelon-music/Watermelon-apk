package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.listening.ListeningRepository
import com.watermelon.data.listening.ListeningStats
import com.watermelon.data.listening.ListeningSummary
import com.watermelon.data.listening.Play
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class StatsUiState(
    val loading: Boolean = true,
    val selected: ListeningSummary? = null,
    /** Newest first: this week, then the 7 before it. */
    val weeks: List<ListeningSummary> = emptyList(),
    val topArtistImage: String? = null
)

@HiltViewModel
class ListeningStatsViewModel @Inject constructor(
    private val repository: ListeningRepository
) : ViewModel() {

    private val _state = MutableStateFlow(StatsUiState())
    val state: StateFlow<StatsUiState> = _state.asStateFlow()

    private var plays: List<Play> = emptyList()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val (thisMonday, _) = ListeningStats.weekOf(LocalDate.now())
            plays = repository.plays(thisMonday.minusWeeks(WEEKS - 1L))
            val weeks = (0 until WEEKS).map { i ->
                val start = thisMonday.minusWeeks(i.toLong())
                ListeningStats.summarize(plays, start, start.plusDays(6))
            }
            _state.update { it.copy(loading = false, weeks = weeks) }
            select(weeks.first())
            repository.upload() // copy the latest to the database too
        }
    }

    fun select(week: ListeningSummary) {
        _state.update { it.copy(selected = week, topArtistImage = null) }
        val artist = week.topArtists.firstOrNull() ?: return
        viewModelScope.launch {
            val img = repository.artistImage(artist.name) ?: artist.coverUrl
            if (_state.value.selected == week) _state.update { it.copy(topArtistImage = img) }
        }
    }

    private companion object { const val WEEKS = 8 }
}
