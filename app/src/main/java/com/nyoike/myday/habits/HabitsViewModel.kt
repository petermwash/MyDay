package com.nyoike.myday.habits

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nyoike.myday.habits.model.*
import java.io.Serializable
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * Restorable editor values. Room histories and animation objects never enter saved state.
 * @property initial Baseline for discard confirmation, including a newly allocated ID.
 * @property draft Unsaved fields. Invalid numbers are retained while editing.
 * @property before Latest persisted version expected by the transaction, null for creation.
 * @property earliest First safe revision date, null when backdating a new habit is allowed.
 * @property discard Whether the user still needs to decide about losing changes.
 * @property saving Prevents a second submission or dismissal before commit.
 * @property error Recoverable validation, storage or conflict message.
 */
data class HabitEditorState(
    val initial: HabitDraft,
    val draft: HabitDraft = initial,
    val before: HabitRule? = null,
    val earliest: LocalDate? = null,
    val discard: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
) : Serializable

/**
 * One small correction draft kept separate from the schedule editor. The original
 * observation travels with the total so a restored draft can detect a stale write.
 * @property day Original identity, rule, date and observation.
 * @property text Up to six digits, temporarily empty while the user is typing.
 * @property discard Whether dismissal of changed input is awaiting confirmation.
 * @property error Storage error shown within the sheet while the total is retained.
 */
data class Adjustment(
    val day: HabitDay, val text: String = day.count.toString(),
    val discard: Boolean = false, val error: String? = null,
) : Serializable

/**
 * State consumed by the clock shortcut, both agendas and the Habits destination.
 * @property today Wall-clock boundary used for future protection and streaks.
 * @property habits Last consistent repository emission, including inactive habits.
 * @property streaks Confirmed progress by identity, precomputed off the main thread.
 * @property open Whether navigation currently shows the tracker.
 * @property detail Stable identity of the full history being inspected, null on the list.
 * @property editor Independent schedule editor, restored after system recreation.
 * @property adjustment Optional numeric edit, pinned to its original date across midnight.
 * @property loading True before the first snapshot on a new subscription.
 * @property failed True after a failed read. Never present an error as an empty tracker.
 * @property pending Habit IDs awaiting a check-in write. Other habits remain usable.
 * @property error User-facing message for a failed check-in, separate from form errors.
 */
data class HabitsState(
    val today: LocalDate,
    val habits: List<Habit> = emptyList(),
    val streaks: Map<String, Streaks> = emptyMap(),
    val open: Boolean = false,
    val detail: String? = null,
    val editor: HabitEditorState? = null,
    val adjustment: Adjustment? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val pending: Set<String> = emptySet(),
    val error: String? = null,
) {
    /** Projects one shared civil [date] without issuing another SQL query or observing clock ticks. */
    fun due(date: LocalDate): List<HabitDay> = habits.map { it.onDate(date, today) }.filter { it.due }
}

/**
 * Activity-scoped owner of the tracker. The Day controller owns the shared selected date.
 * Only midnight and Room emissions trigger streak calculations. Independent check-ins
 * may proceed concurrently while each individual ID is protected against repeated taps.
 *
 * @property saved Navigation and small form values retained by the Activity registry.
 * @property store Shared local persistence boundary.
 * @param initialToday Injectable local boundary, refreshed by the host on resume or rollover.
 * @property worker Background context for projecting histories, replaceable in plain tests.
 */
class HabitsViewModel(
    private val saved: SavedStateHandle,
    private val store: HabitRepository,
    initialToday: LocalDate = LocalDate.now(),
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    /** A day boundary reuses the most recent rows without reopening the Room stream. */
    private val clock = MutableStateFlow(initialToday)

    /** Only the main dispatcher changes navigation and transactional state. */
    private val state = MutableStateFlow(HabitsState(
        today = initialToday, open = saved["open"] ?: false, detail = saved["detail"], editor = saved["form"],
        adjustment = saved["adjustment"],
    ))

    /** Read-only state for lifecycle-aware Compose collection. */
    val uiState = state.asStateFlow()

    /** Cancelling a failed subscription before retry prevents duplicate observers. */
    private var observer: Job? = null

    init {
        reload()
    }

    /** Updates future guards immediately. The latest history is then re-evaluated on [worker]. */
    fun updateToday(date: LocalDate) {
        clock.value = date
    }

    /**
     * Observes the complete local snapshot. Combining with the day inside the stream avoids
     * persisting redundant streak counters that would go stale after backfilled corrections.
     * A failed read disables writes until retry. Cancellation is never a user-facing error.
     */
    fun reload() {
        observer?.cancel()
        state.value = state.value.copy(loading = true, failed = false)
        observer = viewModelScope.launch {
            flow { emitAll(store.observe()) }.combine(clock) { rows, day ->
                Triple(rows, day, rows.associate { it.id to it.streaks(day) })
            }.flowOn(worker).catch { error ->
                if (error !is Exception || error is CancellationException) throw error
                state.value = state.value.copy(loading = false, failed = true, habits = emptyList(), streaks = emptyMap())
            }.collect { (rows, day, runs) ->
                state.value = state.value.copy(habits = rows, today = day, streaks = runs, loading = false)
            }
        }
    }

    /** Opens the list or [id]'s detail. Closing returns to Day's previous surface and date. */
    fun navigate(open: Boolean, id: String? = null) {
        if (state.value.editor != null || state.value.adjustment != null) return
        saved["open"] = open
        saved["detail"] = if (open) id else null
        state.value = state.value.copy(open = open, detail = saved["detail"])
    }

    /** Dismisses only the transient check-in error. The previous stored value remains visible. */
    fun dismissError() {
        state.value = state.value.copy(error = null)
    }

    /** Keeps only the pinned card and its correction in saved state, never a complete history. */
    private fun correction(value: Adjustment?) {
        saved["adjustment"] = value
        state.value = state.value.copy(adjustment = value)
    }

    /** Opens a single correction sheet outside the animated list or outgoing calendar page. */
    fun adjust(day: HabitDay) {
        val current = state.value
        if (day.writable && day.id !in current.pending && current.adjustment == null && current.editor == null) {
            correction(Adjustment(day))
        }
    }

    /** Accepts only bounded integer text. Clearing the field is allowed while replacing a number. */
    fun enterTotal(value: String) {
        val draft = state.value.adjustment ?: return
        if (!draft.discard && draft.day.id !in state.value.pending &&
            value.length <= 6 && value.all { it in '0'..'9' }) correction(draft.copy(text = value, error = null))
    }

    /** Requests confirmation only if the typed total differs from its starting value. */
    fun closeAdjustment() {
        val draft = state.value.adjustment ?: return
        if (draft.day.id !in state.value.pending) {
            correction(if (draft.text == draft.day.count.toString()) null else draft.copy(discard = true))
        }
    }

    /** Resolves a pending discard without writing to Room or modifying a stored count. */
    fun discardAdjustment(confirmed: Boolean) {
        val draft = state.value.adjustment ?: return
        if (draft.discard) correction(if (confirmed) null else draft.copy(discard = false))
    }

    /**
     * Writes the absolute replacement [after] for [day], including null to clear. Never
     * substitute a newly selected day for the tapped card's original day. Conflicts
     * request a fresh action against the latest observation instead of double counting.
     */
    fun record(day: HabitDay, after: CheckIn?) {
        val current = state.value
        val today = clock.value
        val draft = current.adjustment
        if (draft != null && (draft.day != day || draft.discard)) return
        if (!day.writable || day.date > today || day.id in current.pending || current.failed ||
            current.loading || current.editor != null || day.log == after) return
        state.value = current.copy(pending = current.pending + day.id, error = null)
        viewModelScope.launch {
            try {
                store.record(day.id, day.date, today, day.rule, day.log, after)
                if (draft != null) correction(null)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val message = if (error is HabitConflict) "Check-in changed. Review the latest value."
                    else "Couldn’t save this check-in. Try again."
                if (draft != null) correction(draft.copy(error = message))
                else state.value = state.value.copy(error = message)
            } finally {
                state.value = state.value.copy(pending = state.value.pending - day.id)
            }
        }
    }

    /** Saves an unlocked retryable form across process death. The original UUID survives a retry. */
    private fun publish(editor: HabitEditorState?) {
        saved["form"] = editor?.copy(saving = false)
        state.value = state.value.copy(editor = editor)
    }

    /**
     * Starts a habit on [date] or edits [habit]'s latest schedule. A logged day stays
     * unchanged. The form shows the earliest safe date even when opened from past history.
     */
    fun edit(date: LocalDate, habit: Habit? = null) {
        val current = state.value
        if (current.editor != null || current.adjustment != null || current.failed || current.loading ||
            habit?.id in current.pending) return
        val before = habit?.rules?.last()
        val earliest = habit?.earliestEdit(clock.value)
        val draft = if (habit == null || before == null || earliest == null) {
            HabitDraft(UUID.randomUUID().toString(), date)
        } else {
            val start = maxOf(earliest, date)
            HabitDraft(habit.id, start, before.name, before.goal, before.target.toString(),
                before.unit, before.weekdays, before.end?.takeIf { it >= start }, before.mode)
        }
        publish(HabitEditorState(draft, before = before, earliest = earliest))
    }

    /** Applies the newest field [update] while limiting saved-state size and preserving identity. */
    fun change(update: (HabitDraft) -> HabitDraft) {
        val form = state.value.editor ?: return
        if (form.saving || form.discard) return
        val draft = update(form.draft)
        if (draft.id != form.initial.id || draft.name.length > 100 || draft.unit.length > 24 ||
            draft.target.length > 6 || draft.target.any { it !in '0'..'9' }) return
        publish(form.copy(draft = draft, error = null))
    }

    /** Back and backdrop taps share actual dirty checking. A pending transaction owns dismissal. */
    fun close() {
        val form = state.value.editor ?: return
        if (!form.saving) publish(if (form.initial == form.draft) null else form.copy(discard = true))
    }

    /** Drops just the unsaved draft on confirmation or returns to exactly the same fields. */
    fun discard(confirmed: Boolean) {
        val form = state.value.editor ?: return
        if (form.discard) publish(if (confirmed) null else form.copy(discard = false))
    }

    /**
     * Validates calendar constraints again after midnight. A rejected write keeps every
     * field available. On successful creation [created] can reveal a different start day.
     */
    fun save(created: (LocalDate) -> Unit) {
        val form = state.value.editor ?: return
        if (form.saving || form.discard) return
        val issue = form.draft.error(form.earliest?.let { maxOf(it, clock.value) })
        if (issue != null) {
            publish(form.copy(error = issue))
            return
        }
        publish(form.copy(saving = true, error = null))
        viewModelScope.launch {
            try {
                store.revise(form.draft.id, form.before, form.draft.rule())
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                publish(form.copy(error = if (error is HabitConflict)
                    "Schedule or check-ins changed. Reopen the editor to review." else "Couldn’t save. Try again."))
                return@launch
            }
            publish(null)
            if (form.before == null) created(form.draft.from)
        }
    }
}
