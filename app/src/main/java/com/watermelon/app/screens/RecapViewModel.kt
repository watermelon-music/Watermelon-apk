package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.listening.ListeningRepository
import com.watermelon.data.listening.ListeningStats
import com.watermelon.data.listening.ListeningSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Month
import javax.inject.Inject

data class RecapUiState(
    val loading: Boolean = true,
    val year: Int = RecapViewModel.recapYear(),
    val summary: ListeningSummary? = null,
    /** Real artist photos for the top artists, by name. */
    val artistImages: Map<String, String> = emptyMap()
)

@HiltViewModel
class RecapViewModel @Inject constructor(
    private val repository: ListeningRepository
) : ViewModel() {

    private val _state = MutableStateFlow(RecapUiState())
    val state: StateFlow<RecapUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val year = recapYear()
            val from = LocalDate.of(year, 1, 1)
            val to = LocalDate.of(year, 12, 31)
            // Worked out by the cloud from everything uploaded; the phone's own copy if offline.
            val summary = repository.summary(from, to, monthly = true)
            _state.value = RecapUiState(loading = false, year = year, summary = summary)
            val images = summary.topArtists.take(5).map { a -> async { repository.artistImage(a.name)?.let { a.name to it } } }
                .awaitAll().filterNotNull().toMap()
            _state.value = _state.value.copy(artistImages = images)
        }
    }

    companion object {
        /** In January the Recap is about last year; the rest of the year it's "this year so far". */
        fun recapYear(today: LocalDate = LocalDate.now()): Int =
            if (today.month == Month.JANUARY) today.year - 1 else today.year

        /** The Recap is shown only from 1 December to the end of 1 January. */
        fun isRecapSeason(today: LocalDate = LocalDate.now()): Boolean =
            today.month == Month.DECEMBER || (today.month == Month.JANUARY && today.dayOfMonth == 1)

        /** 1 January: the Recap says Happy New Year. */
        fun isNewYearsDay(today: LocalDate = LocalDate.now()): Boolean =
            today.month == Month.JANUARY && today.dayOfMonth == 1
    }
}
