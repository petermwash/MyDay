package com.nyoike.myday.day

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlannerDraft
import com.nyoike.myday.day.model.PlannerRepository
import com.nyoike.myday.day.model.toDraft
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * A single bounded, recoverable editing session. Keeping the starting draft makes discard
 * confirmation depend on actual changes, including changes reverted before pressing Back.
 *
 * @property initial Reference for dirty checking and the original item identity.
 * @property draft Current fields. Partial input is allowed until submission.
 * @property editing Whether this form replaces an existing item.
 * @property attempted Makes a blank title error visible after a failed submission.
 * @property saving Locks editing, Back and duplicate taps during the database transaction.
 * @property saveFailed Keeps a recoverable write error visible next to the retry button.
 * @property confirmDiscard True while the editor awaits an explicit decision about unsaved work.
 */
data class EditorState(
    val initial: PlannerDraft,
    val draft: PlannerDraft = initial,
    val editing: Boolean = false,
    val attempted: Boolean = false,
    val confirmDiscard: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
) : Serializable

/**
 * Owns the modal draft separately from Day navigation. All commands run on the main thread.
 * The session is cleared only after Room commits the item or the user discards it.
 * A recreated Activity can therefore resume editing independently of the closing animation.
 *
 * @property saved Registry containing only the small form and its original values.
 * @property repository Shared Room contract used for overlap checks and acknowledged writes.
 */
class PlannerEditorViewModel(
    private val saved: SavedStateHandle,
    private val repository: PlannerRepository,
) : ViewModel() {
    /** Null represents a closed form and also prevents a second save while the exit plays. */
    private val state = MutableStateFlow(saved.get<EditorState>("editor"))

    /** The editor observes this read-only stream and keeps animation progress local. */
    val uiState = state.asStateFlow()

    /**
     * Checks the draft's own date even when it differs from Day. Include tomorrow's starts
     * for overnight conflicts and yesterday's carry-over through the repository contract.
     * Only date or mode changes switch queries. A null result reports an unavailable check
     * without turning an advisory overlap warning into a reason to lose the draft.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val nearby = state.map { it?.draft?.takeIf { draft -> draft.timed }?.date }
        .distinctUntilChanged()
        .flatMapLatest { date ->
            flow<List<PlanItem>?> {
                emit(emptyList())
                if (date != null) emitAll(repository.observe(date, date.plusDays(1)))
            }.catch { error ->
                if (error !is Exception || error is CancellationException) throw error
                emit(null)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    /**
     * Never restore a locked form after process death. The operation may already have
     * committed. Retain the same ID so a manual retry still addresses the original row.
     */
    private fun publish(value: EditorState?) {
        saved["editor"] = if (value?.saving == true) value.copy(saving = false) else value
        state.value = value
    }

    /**
     * Opens a blank activity on [date] or loads [item] with its own start date. An AM
     * selection starts at 09:00 and PM at 14:00. Repeated taps preserve the first draft.
     *
     * @param morning Which half-day supplied the Add action.
     */
    fun open(date: LocalDate, morning: Boolean, item: PlanItem? = null) {
        if (state.value != null) return
        val start = LocalTime.of(if (morning) 9 else 14, 0)
        val draft = item?.toDraft() ?: PlannerDraft(
            UUID.randomUUID().toString(), date, start = start, end = start.plusMinutes(90),
        )
        publish(EditorState(draft, editing = item != null))
    }

    /**
     * Applies [change] to the latest fields, avoiding stale copies during rapid ribbon drags.
     * The form cannot change identity or grow beyond the documented saved-state bounds.
     */
    fun change(change: (PlannerDraft) -> PlannerDraft) {
        val session = state.value ?: return
        if (session.confirmDiscard || session.saving) return
        val draft = change(session.draft)
        if (draft.id != session.initial.id || draft.title.length > 120 || draft.notes.length > 2000) return
        // Titles are shared by cards and curved labels, where embedded line breaks are invalid.
        publish(session.copy(saveFailed = false, draft = draft.copy(title = draft.title.replace('\n', ' ').replace('\r', ' '))))
    }

    /** Closes a clean form immediately and asks before losing an edited draft. */
    fun requestClose() {
        val session = state.value ?: return
        if (session.saving) return
        publish(if (session.initial == session.draft) null else session.copy(confirmDiscard = true))
    }

    /** Resolves the confirmation. A cancelled prompt returns to the unchanged form. */
    fun resolveDiscard(discard: Boolean) {
        val session = state.value ?: return
        if (session.confirmDiscard) publish(if (discard) null else session.copy(confirmDiscard = false))
    }

    /**
     * Freezes one validated submission and commits in the ViewModel scope, independently
     * of composition and the exit animation. A failed write unlocks the exact draft for
     * retry. Lifecycle cancellation propagates and never becomes a false success.
     *
     * @param reveal Receives the committed identity and date for Day navigation only.
     * Pass a retained ViewModel method, never an Activity or a composition callback.
     */
    fun save(reveal: (PlanItem) -> Unit) {
        val session = state.value ?: return
        if (session.confirmDiscard || session.saving) return
        val item = session.draft.itemOrNull()
        if (item == null) {
            publish(session.copy(attempted = true))
            return
        }
        publish(session.copy(saving = true, saveFailed = false))
        viewModelScope.launch {
            try {
                repository.save(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publish(session.copy(saveFailed = true))
                return@launch
            }
            reveal(item)
            publish(null)
        }
    }
}
