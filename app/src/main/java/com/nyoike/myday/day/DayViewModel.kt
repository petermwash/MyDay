package com.nyoike.myday.day

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Immutable browsing choices for the clock and calendar. Null values mean "follow now".
 *
 * @property date Pinned local day, independent of the live clock. Null rolls over at midnight.
 * @property morning Explicit AM/PM selection, or null to follow local noon and midnight.
 * @property dark Explicit appearance, or null until the user overrides the system theme.
 * @property surface Which controller should receive input and Back.
 */
data class DayUiState(
    val date: LocalDate? = null,
    val morning: Boolean? = null,
    val dark: Boolean? = null,
    val surface: DaySurface = DaySurface.Clock,
) {
    /** Resolves the date against the same wall-time snapshot used for the half-day label. */
    fun displayedDate(now: LocalDateTime): LocalDate = date ?: now.toLocalDate()

    /** Returns the half-day shown on the schedule tracks, independent of the hands. */
    fun showsMorning(now: LocalDateTime): Boolean = morning ?: (now.hour < 12)
}

/** Mutually exclusive surfaces prevent an invisible panel from retaining focus or eating taps. */
enum class DaySurface {
    /** The large clock and its three activity tracks. */
    Clock,
    /** The selected day's summary with the clock reduced to an inset. */
    Details,
    /** The full-screen date carousel and agenda. */
    Calendar,
}

/**
 * Owns Day navigation and the selected date. Views animate towards these choices, so interrupting
 * a flip or rotating the phone cannot select a different date halfway through the transition.
 *
 * @property saved Android's saved-state registry. Stores primitives for system recreation.
 * The current wall time is always resampled by the visible view and is never saved here.
 */
class DayViewModel(private val saved: SavedStateHandle) : ViewModel() {
    /** Mutable state stays private so every change also updates the restoration keys. */
    private val state = MutableStateFlow(
        DayUiState(
            date = saved.get<Long>("date")?.let(LocalDate::ofEpochDay),
            morning = saved["morning"],
            dark = saved["dark"],
            surface = saved.get<String>("surface")?.let(DaySurface::valueOf) ?: DaySurface.Clock,
        ),
    )

    /** Latest consistent selection, observable by the route and its tests. */
    val uiState = state.asStateFlow()

    /** Persists small choices on the main thread and emits one coherent state for the change. */
    private fun publish(next: DayUiState) {
        saved["date"] = next.date?.toEpochDay()
        saved["morning"] = next.morning
        saved["dark"] = next.dark
        saved["surface"] = next.surface.name
        state.value = next
    }

    /** Moves between the clock, dashboard and calendar without losing the date being browsed. */
    fun show(surface: DaySurface) = publish(state.value.copy(surface = surface))

    /** Pins [date] even when it happens to equal today. Only [followNow] opts into rollover. */
    fun selectDate(date: LocalDate) = publish(state.value.copy(date = date))

    /** Rejoins local day and half-day boundaries and returns to the main dial. */
    fun followNow() = publish(state.value.copy(date = null, morning = null, surface = DaySurface.Clock))

    /** Selects the requested period. The hands keep displaying the device time. */
    fun setMorning(morning: Boolean) = publish(state.value.copy(morning = morning))

    /** Sets the destination appearance without retaining any Compose animation or activity reference. */
    fun setDark(dark: Boolean) = publish(state.value.copy(dark = dark))
}
