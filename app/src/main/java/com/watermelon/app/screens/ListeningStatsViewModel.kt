package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.listening.ListeningRepository
import com.watermelon.data.listening.ListeningStats
import com.watermelon.data.listening.ListeningSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

enum class StatsPeriod(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year") }

data class StatsUiState(
    val period: StatsPeriod = StatsPeriod.WEEK,
    /** 0 = the current week/month/year, 1 = the one before, ... */
    val back: Int = 0,
    val loading: Boolean = true,
    val summary: ListeningSummary? = null,
    /** Real artist photos for the top artists, by name. */
    val artistImages: Map<String, String> = emptyMap(),
    /** Every date with music; null until known. */
    val listenedDays: Set<LocalDate>? = null
) {
    val from: LocalDate get() = StatsRange.from(period, back)
    val to: LocalDate get() = StatsRange.to(period, back)
    val title: String get() = StatsRange.title(period, back)
    /** The nearest earlier / later period with music in it; periods without any are skipped. */
    val olderBack: Int? get() = listenedDays?.map { StatsRange.back(period, it) }?.filter { it > back }?.minOrNull()
    val newerBack: Int? get() = if (back == 0) null else
        listenedDays?.map { StatsRange.back(period, it) }?.filter { it in 0 until back }?.maxOrNull() ?: 0
    /** "21 – 23 Dec": the dates in this period that have music. Null when there are none, and for a year. */
    val dates: String? get() {
        // The year's total can be older than the songs: these dates would look like all of it.
        if (period == StatsPeriod.YEAR) return null
        val days = listenedDays?.filter { it in from..to }?.takeIf { it.isNotEmpty() } ?: return null
        val first = days.min(); val last = days.max()
        val full = DateTimeFormatter.ofPattern("d MMM")
        return when {
            first == last -> first.format(full)
            first.month == last.month && first.year == last.year -> "${first.dayOfMonth} – ${last.format(full)}"
            else -> "${first.format(full)} – ${last.format(full)}"
        }
    }
}

object StatsRange {
    private val today get() = LocalDate.now()
    fun from(p: StatsPeriod, back: Int): LocalDate = when (p) {
        StatsPeriod.WEEK -> ListeningStats.weekOf(today).first.minusWeeks(back.toLong())
        StatsPeriod.MONTH -> today.withDayOfMonth(1).minusMonths(back.toLong())
        StatsPeriod.YEAR -> today.withDayOfYear(1).minusYears(back.toLong())
    }
    /** How many periods before the current one [day] is in. */
    fun back(p: StatsPeriod, day: LocalDate): Int = when (p) {
        StatsPeriod.WEEK -> ChronoUnit.WEEKS.between(ListeningStats.weekOf(day).first, from(p, 0))
        StatsPeriod.MONTH -> ChronoUnit.MONTHS.between(day.withDayOfMonth(1), from(p, 0))
        StatsPeriod.YEAR -> (from(p, 0).year - day.year).toLong()
    }.toInt()
    fun to(p: StatsPeriod, back: Int): LocalDate = from(p, back).let { f ->
        when (p) {
            StatsPeriod.WEEK -> f.plusDays(6)
            StatsPeriod.MONTH -> f.with(TemporalAdjusters.lastDayOfMonth())
            StatsPeriod.YEAR -> f.with(TemporalAdjusters.lastDayOfYear())
        }
    }
    fun title(p: StatsPeriod, back: Int): String {
        val f = from(p, back); val t = to(p, back)
        return when {
            back == 0 && p == StatsPeriod.WEEK -> "This week"
            back == 1 && p == StatsPeriod.WEEK -> "Last week"
            back == 0 && p == StatsPeriod.MONTH -> "This month"
            back == 0 && p == StatsPeriod.YEAR -> "This year"
            p == StatsPeriod.WEEK -> "${f.format(DateTimeFormatter.ofPattern("d MMM"))} – ${t.format(DateTimeFormatter.ofPattern("d MMM"))}"
            p == StatsPeriod.MONTH -> f.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
            else -> f.year.toString()
        }
    }
}

@HiltViewModel
class ListeningStatsViewModel @Inject constructor(
    private val repository: ListeningRepository
) : ViewModel() {

    private val _state = MutableStateFlow(StatsUiState())
    val state: StateFlow<StatsUiState> = _state.asStateFlow()
    private var job: Job? = null

    init { load() }

    fun setPeriod(p: StatsPeriod) { if (p != _state.value.period) { _state.update { it.copy(period = p, back = 0) }; load() } }
    fun older() = goTo(_state.value.olderBack)
    fun newer() = goTo(_state.value.newerBack)
    private fun goTo(back: Int?) { if (back != null) { _state.update { it.copy(back = back) }; load() } }

    fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            val s = _state.value
            _state.update { it.copy(loading = true) }
            val summary = repository.summary(s.from, s.to, monthly = s.period == StatsPeriod.YEAR)
            val days = repository.listenedDays()
            _state.update { it.copy(loading = false, summary = summary, listenedDays = days) }
            val images = summary.topArtists.take(6).map { a ->
                async { (repository.artistImage(a.name) ?: a.coverUrl)?.let { a.name to it } }
            }.awaitAll().filterNotNull().toMap()
            _state.update { if (it.summary === summary) it.copy(artistImages = images) else it }
        }
    }
}
