package com.nyoike.myday.day

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlannerDraft
import com.nyoike.myday.day.model.toDraft
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A single bounded, recoverable editing session. Keeping the starting draft makes discard
 * confirmation depend on actual changes, including changes reverted before pressing Back.
 *
 * @property initial Reference for dirty checking and the original item identity.
 * @property draft Current fields. Partial input is allowed until submission.
 * @property editing Whether this form replaces an existing item.
 * @property attempted Makes a blank title error visible after a failed submission.
 * @property confirmDiscard True while the editor awaits an explicit decision about unsaved work.
 */
data class EditorState(
    val initial: PlannerDraft,
    val draft: PlannerDraft = initial,
    val editing: Boolean = false,
    val attempted: Boolean = false,
    val confirmDiscard: Boolean = false,
) : Serializable

/**
 * Owns the modal draft separately from Day navigation. All commands run on the main thread.
 * The session is cleared only after the Day owner accepts an item or the user discards it.
 * A recreated Activity can therefore resume editing independently of the closing animation.
 *
 * @property saved Registry containing only the small form and its original values.
 */
class PlannerEditorViewModel(private val saved: SavedStateHandle) : ViewModel() {
    /** Null represents a closed form and also prevents a second save while the exit plays. */
    private val state = MutableStateFlow(saved.get<EditorState>("editor"))

    /** The editor observes this read-only stream and keeps animation progress local. */
    val uiState = state.asStateFlow()

    /** Keeps transient process restoration and the active composition on the same snapshot. */
    private fun publish(value: EditorState?) {
        saved["editor"] = value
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
        if (session.confirmDiscard) return
        val draft = change(session.draft)
        if (draft.id != session.initial.id || draft.title.length > 120 || draft.notes.length > 2000) return
        // Titles are shared by cards and curved labels, where embedded line breaks are invalid.
        publish(session.copy(draft = draft.copy(title = draft.title.replace('\n', ' ').replace('\r', ' '))))
    }

    /** Closes a clean form immediately and asks before losing an edited draft. */
    fun requestClose() {
        val session = state.value ?: return
        publish(if (session.initial == session.draft) null else session.copy(confirmDiscard = true))
    }

    /** Resolves the confirmation. A cancelled prompt returns to the unchanged form. */
    fun resolveDiscard(discard: Boolean) {
        val session = state.value ?: return
        if (session.confirmDiscard) publish(if (discard) null else session.copy(confirmDiscard = false))
    }

    /**
     * Validates against the newest fields and calls [accept] synchronously before dismissal.
     * Invalid input stays visible. The same stable ID makes delivery idempotent in Day.
     * Animations may be cancelled or disabled without losing an accepted item.
     */
    fun save(accept: (PlanItem) -> Unit) {
        val session = state.value ?: return
        if (session.confirmDiscard) return
        val item = session.draft.itemOrNull()
        if (item == null) {
            publish(session.copy(attempted = true))
            return
        }
        accept(item)
        publish(null)
    }
}
