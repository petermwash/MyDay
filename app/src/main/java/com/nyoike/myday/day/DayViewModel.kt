package com.nyoike.myday.day

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlannerRepository
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * Immutable browsing choices for the clock and calendar. Null values mean "follow now".
 *
 * @property date Pinned local day, independent of the live clock. Null rolls over at midnight.
 * @property morning Explicit AM/PM selection, or null to follow local noon and midnight.
 * @property dark Explicit appearance, or null until the user overrides the system theme.
 * @property surface Which controller should receive input and Back.
 * @property items Latest Room snapshot for the visible day, including overnight carry-over.
 * @property loading Waiting for the first result for this date. An empty result is separate.
 * @property loadFailed A read failed. The user can retry without losing navigation state.
 * @property pending IDs with a completion write in progress, shared by both agenda views.
 * @property completionFailed A completion write failed. The persisted value remains authoritative.
 * @property selectedId ID of a highlighted card or arc. Cleared on unrelated navigation.
 */
data class DayUiState(
    val date: LocalDate? = null,
    val morning: Boolean? = null,
    val dark: Boolean? = null,
    val surface: DaySurface = DaySurface.Clock,
    val items: List<PlanItem> = emptyList(),
    val selectedId: String? = null,
    val loading: Boolean = false,
    val loadFailed: Boolean = false,
    val pending: Set<String> = emptySet(),
    val completionFailed: Boolean = false,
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
 * @property repository Shared storage boundary. Only its observed rows populate the UI.
 * @param initialToday Local date used before the first visible clock sample, injectable in tests.
 */
class DayViewModel(
    private val saved: SavedStateHandle,
    private val repository: PlannerRepository,
    initialToday: LocalDate = LocalDate.now(),
) : ViewModel() {
    /** Follows the same local date as the clock, even when browsing a pinned date. */
    private var today = initialToday

    /** One active window. Changing days cancels the previous query and its invalidation observer. */
    private var observation: Job? = null

    /** Mutable state stays private so every change also updates the restoration keys. */
    private val state = MutableStateFlow(
        DayUiState(
            selectedId = saved["selection"],
            date = saved.get<Long>("date")?.let(LocalDate::ofEpochDay),
            morning = saved["morning"],
            dark = saved["dark"],
            surface = saved.get<String>("surface")?.let(DaySurface::valueOf) ?: DaySurface.Clock,
        ),
    )

    /** Latest consistent selection, observable by the route and its tests. */
    val uiState = state.asStateFlow()

    init {
        reload()
    }

    /**
     * Starts or retries the current date. Clear stale rows before collecting so a slow read
     * cannot show yesterday as today's agenda. Collect on the main dispatcher for serialized
     * state changes. Room runs SQL separately. Cancellation never surfaces as a read error.
     */
    fun reload() {
        observation?.cancel()
        val date = state.value.date ?: today
        state.value = state.value.copy(items = emptyList(), loading = true, loadFailed = false)
        observation = viewModelScope.launch {
            flow { emitAll(repository.observe(date)) }
                .catch { error ->
                    if (error !is Exception || error is CancellationException) throw error
                    state.value = state.value.copy(loading = false, loadFailed = true)
                }
                .collect { rows ->
                    state.value = state.value.copy(items = rows, loading = false, loadFailed = false)
                }
        }
    }

    /**
     * Receives [date] only at a calendar boundary or after resume. A pinned day ignores
     * device rollover. A following screen drops any highlight from the previous day.
     */
    fun updateToday(date: LocalDate) {
        if (today == date) return
        today = date
        if (state.value.date == null) {
            publish(state.value.copy(selectedId = null))
            reload()
        }
    }

    /** Stores small choices only. A new date replaces the query, a flip or clock tick never does. */
    private fun publish(next: DayUiState) {
        val changed = (state.value.date ?: today) != (next.date ?: today)
        saved["selection"] = next.selectedId
        saved["date"] = next.date?.toEpochDay()
        saved["morning"] = next.morning
        saved["dark"] = next.dark
        saved["surface"] = next.surface.name
        state.value = if (changed) next.copy(items = emptyList(), loading = true, completionFailed = false) else next
        if (changed) reload()
    }

    /** Moves between the clock, dashboard and calendar without losing the date being browsed. */
    fun show(surface: DaySurface) = publish(state.value.copy(surface = surface, selectedId = null))

    /** Pins [date] even when it happens to equal today. Only [followNow] opts into rollover. */
    fun selectDate(date: LocalDate) = publish(state.value.copy(date = date, selectedId = null))

    /** Rejoins local day and half-day boundaries and returns to the main dial. */
    fun followNow() = publish(state.value.copy(
        date = null, morning = null, surface = DaySurface.Clock, selectedId = null,
    ))

    /** Selects the requested period. The hands keep displaying the device time. */
    fun setMorning(morning: Boolean) = publish(state.value.copy(morning = morning, selectedId = null))

    /** Sets the destination appearance without retaining any Compose animation or activity reference. */
    fun setDark(dark: Boolean) = publish(state.value.copy(dark = dark))

    /**
     * Reveals [item] after the editor has received a successful database acknowledgement.
     * The highlighted ID survives the gap until Room emits the committed row. An edit on the
     * same date relies on invalidation, including when the number of items stays constant.
     */
    fun reveal(item: PlanItem) {
        val old = state.value
        val time = item.activity?.start ?: item.due
        publish(old.copy(
            date = item.date, morning = time?.let { it.hour < 12 } ?: old.morning,
            selectedId = item.id,
            surface = if (item.activity == null) DaySurface.Details else DaySurface.Clock,
        ))
        if (state.value.loadFailed) reload()
    }

    /**
     * Expands or collapses the item with [id]. A tap on an arc opens its details. A tap on
     * an agenda card preserves the calendar when present. Overnight continuations use the
     * visible day's morning instead of jumping back to the preceding date.
     *
     * @param day Calendar date represented by the tapped projection.
     */
    fun selectItem(id: String, day: LocalDate) {
        val old = state.value
        val item = old.items.find { it.id == id } ?: return
        val period = item.activity?.let { it.start.hour < 12 || item.date < day }
        val fromClock = old.surface == DaySurface.Clock
        val unselect = !fromClock && old.selectedId == id
        publish(old.copy(
            surface = if (fromClock) DaySurface.Details else old.surface,
            selectedId = if (unselect) null else id,
            morning = if (fromClock || unselect) old.morning else period ?: old.morning,
        ))
    }

    /**
     * Requests one completion change for [id]. Ignore duplicate taps while the write is
     * pending. The SQL operation touches no other fields. On failure the checkbox keeps
     * its database value and the user can try again. Never publish a stale captured list
     * after suspension, since the selected date or other items may already have changed.
     */
    fun toggleDone(id: String) {
        val old = state.value
        if (id in old.pending) return
        val item = old.items.find { it.id == id } ?: return
        state.value = old.copy(pending = old.pending + id, completionFailed = false)
        viewModelScope.launch {
            try {
                repository.setDone(id, !item.done)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.value = state.value.copy(completionFailed = true)
            } finally {
                state.value = state.value.copy(pending = state.value.pending - id)
            }
        }
    }
}
