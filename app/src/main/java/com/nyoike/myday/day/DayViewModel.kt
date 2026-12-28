package com.nyoike.myday.day

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nyoike.myday.day.data.AppearanceStore
import com.nyoike.myday.day.model.PlanChange
import com.nyoike.myday.day.model.PlanConflict
import com.nyoike.myday.day.model.PlanItem
import java.io.IOException
import java.io.Serializable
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
 * A short-lived acknowledgement. Only the latest visible change can be undone.
 *
 * @property text Non-sensitive message announced once to assistive technology.
 * @property undo Exact inverse command. Null for an informational message.
 */
data class DayNotice(val text: String, val undo: PlanChange? = null) : Serializable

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
 * @property deleting Original row awaiting confirmation. Survives system recreation.
 * @property notice Latest acknowledgement or retry. Android restores this one inverse only.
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
    val deleting: PlanItem? = null,
    val notice: DayNotice? = null,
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
 * @property appearance Optional persistent preference file, omitted by isolated test fixtures.
 * @param initialToday Local date used before the first visible clock sample, injectable in tests.
 */
class DayViewModel(
    private val saved: SavedStateHandle,
    private val repository: PlannerRepository,
    initialToday: LocalDate = LocalDate.now(),
    private val appearance: AppearanceStore? = null,
) : ViewModel() {
    /** Follows the same local date as the clock, even when browsing a pinned date. */
    private var today = initialToday

    /** One active window. Changing days cancels the previous query and its invalidation observer. */
    private var observation: Job? = null

    /** Mutable state stays private so every change also updates the restoration keys. */
    private val state = MutableStateFlow(
        DayUiState(
            deleting = saved["deleting"],
            notice = saved["notice"],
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
        if (appearance != null && state.value.dark == null) viewModelScope.launch {
            try {
                val stored = appearance.read()
                if (state.value.dark == null && stored != null) publish(state.value.copy(dark = stored))
            } catch (_: IOException) {
                // A preference failure must never stop the planner from loading.
                if (state.value.dark == null) notifyUser(DayNotice("Couldn’t load your theme."))
            }
        }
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
        saved["deleting"] = next.deleting
        saved["notice"] = next.notice
        saved["date"] = next.date?.toEpochDay()
        saved["morning"] = next.morning
        saved["dark"] = next.dark
        saved["surface"] = next.surface.name
        state.value = if (changed) next.copy(items = emptyList(), loading = true, completionFailed = false) else next
        if (changed) reload()
    }

    /** Moves between the clock, dashboard and calendar without losing the date being browsed. */
    fun show(surface: DaySurface) = publish(state.value.copy(surface = surface, selectedId = null))

    /**
     * Pins [date] even if it is today. Stop swipes at the same calendar bounds as the
     * direct picker so a selected day can always be opened again in the editor.
     */
    fun selectDate(date: LocalDate) {
        if (date.year in 1..9999) publish(state.value.copy(date = date, selectedId = null))
    }

    /** Rejoins local day and half-day boundaries and returns to the main dial. */
    fun followNow() = publish(state.value.copy(
        date = null, morning = null, surface = DaySurface.Clock, selectedId = null,
    ))

    /** Selects the requested period. The hands keep displaying the device time. */
    fun setMorning(morning: Boolean) = publish(state.value.copy(morning = morning, selectedId = null))

    /** Starts the reveal immediately, then persists [dark] independently of the Room schedule. */
    fun setDark(dark: Boolean) {
        publish(state.value.copy(dark = dark))
        if (appearance != null) viewModelScope.launch {
            try {
                appearance.write(dark)
            } catch (_: IOException) {
                notifyUser(DayNotice("Couldn’t save your theme."))
            }
        }
    }

    /**
     * Receives one editor acknowledgement. Retain an inverse for edits and moves.
     * New entries already open highlighted and can be removed from their agenda menu.
     */
    fun savedPlan(change: PlanChange) {
        val item = requireNotNull(change.after)
        reveal(item)
        val before = change.before
        val message = when {
            before == null || before == item -> null
            before.date != item.date || before.activity != item.activity || before.due != item.due ->
                DayNotice("Plan rescheduled", change.inverse())
            else -> DayNotice("Changes saved", change.inverse())
        }
        notifyUser(message)
    }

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

    /** Opens confirmation for an exact snapshot. A later edit makes the delete fail safely. */
    fun requestDelete(item: PlanItem) {
        if (item.id !in state.value.pending) publish(state.value.copy(deleting = item))
    }

    /** Dismisses the prompt. Only a positive [confirmed] commits a conditional deletion. */
    fun resolveDelete(confirmed: Boolean) {
        val item = state.value.deleting ?: return
        publish(state.value.copy(deleting = null))
        if (confirmed) perform(PlanChange(item, null), "Plan deleted")
    }

    /** Requests an absolute completion value, shared by both days of an overnight entry. */
    fun toggleDone(id: String) {
        val item = state.value.items.find { it.id == id } ?: return
        perform(PlanChange(item, item.copy(done = !item.done)), if (item.done) "Plan reopened" else "Plan completed")
    }

    /** Stores at most one recoverable change. A dismissed operation releases its snapshots. */
    private fun notifyUser(notice: DayNotice?) = publish(state.value.copy(notice = notice))

    /**
     * Applies only the currently displayed action. A timeout from a previous acknowledgement
     * cannot dismiss its replacement. A failed undo leaves the inverse available for retry.
     */
    fun resolveNotice(notice: DayNotice, undo: Boolean) {
        if (notice != state.value.notice) return
        val operation = notice.undo
        if (undo && operation != null) perform(operation, null) else notifyUser(null)
    }

    /**
     * Serializes taps per identity. Room validates the exact previous row in a transaction.
     * [message] is null only for undo, which navigates to the restored date and offers no
     * second inverse. A stale command never overwrites a newer change. Failures leave
     * database snapshots untouched, and cancelled ViewModels never report success.
     */
    private fun perform(operation: PlanChange, message: String?) {
        val id = operation.id
        if (id in state.value.pending) return
        val completion = operation.before != null && operation.after != null &&
            operation.before.done != operation.after.done
        state.value = state.value.copy(pending = state.value.pending + id, completionFailed = false)
        viewModelScope.launch {
            try {
                repository.commit(operation)
                if (operation.after == null && state.value.selectedId == id) {
                    publish(state.value.copy(selectedId = null))
                }
                if (message == null) {
                    val restored = operation.after
                    if (restored != null && !completion) reveal(restored)
                    notifyUser(null)
                } else {
                    notifyUser(DayNotice(message, operation.inverse()))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: PlanConflict) {
                notifyUser(DayNotice("This plan changed. Review it and try again."))
            } catch (_: Exception) {
                when {
                    message == null -> notifyUser(DayNotice("Couldn’t undo. Try again.", operation))
                    completion -> state.value = state.value.copy(completionFailed = true)
                    else -> notifyUser(DayNotice("Couldn’t delete. Your plan is still here."))
                }
            } finally {
                state.value = state.value.copy(pending = state.value.pending - id)
            }
        }
    }
}
