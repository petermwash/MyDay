package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.EditorMode
import com.nyoike.myday.day.PlannerEditorViewModel
import com.nyoike.myday.day.model.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Regression checks for reversible actions, draft recovery and discontinuous wall clocks. */
class DayActionsTest {
    /** Immediate main dispatcher so each acknowledgement is visible at the assertion boundary. */
    @get:Rule
    val dispatcher = MainDispatcherRule()

    /** Year-end night shift exercises a change spanning two calendars and two clock faces. */
    private val source = PlanItem(
        "source", LocalDate.of(2027, 12, 31), "Stock take", "Bring keys",
        ActivitySlot(LocalTime.of(23, 50), LocalTime.of(0, 35), true, Track.Focus),
        done = true, zoneId = "Africa/Nairobi",
    )

    /** Starts with exactly one completed activity, including its original zone and notes. */
    private val store = PlannerFixture().apply { rows.value = listOf(source) }

    /** Cancellation never writes. The copy receives its own identity and is always unchecked. */
    @Test
    fun duplicateKeepsEveryFieldExceptCompletionAndIdentity() {
        val editor = PlannerEditorViewModel(SavedStateHandle(), store)
        editor.duplicate(source)
        assertEquals(EditorMode.Duplicate, editor.uiState.value!!.mode)
        editor.requestClose()
        assertEquals(0, store.writes)
        editor.duplicate(source)
        val id = editor.uiState.value!!.draft.id
        assertNotEquals(source.id, id)
        editor.save { assertNull(it.before) }
        assertEquals(listOf(source, source.copy(id = id, done = false)), store.rows.value)
    }

    /** The inverse moves the original row back with one completion flag and no stale arc. */
    @Test
    fun rescheduleAndUndoMoveBothHalvesOfOneActivity() {
        val editor = PlannerEditorViewModel(SavedStateHandle(), store)
        val day = DayViewModel(SavedStateHandle(), store, source.date.plusDays(1))
        val target = source.date.plusDays(90)
        editor.reschedule(day.uiState.value.items.single())
        editor.save { fail("Unchanged schedule was written") }
        editor.change { it.copy(date = target) }
        editor.save(day::savedPlan)
        assertEquals(source.copy(date = target), day.uiState.value.items.single())
        assertEquals(false, day.uiState.value.morning)
        assertTrue(store.rows.value.agenda(source.date.plusDays(1)).isEmpty())
        assertEquals(source.id, store.rows.value.arcs(target.plusDays(1), true).single().item.id)
        day.resolveNotice(day.uiState.value.notice!!, true)
        assertEquals(source, day.uiState.value.items.single())
        assertEquals(source.date, day.uiState.value.date)
        assertTrue(store.rows.value.agenda(target).isEmpty())
    }

    /** Recreating the owner retains only a pending undo. A failed restore can be retried once. */
    @Test
    fun deleteCancelFailureRetryAndRecreation() {
        val handle = SavedStateHandle()
        val day = DayViewModel(handle, store, source.date)
        day.requestDelete(source)
        day.resolveDelete(false)
        assertEquals(0, store.writes)
        store.failWrites = true
        day.requestDelete(source)
        day.resolveDelete(true)
        assertEquals(source, store.rows.value.single())
        assertNull(day.uiState.value.notice!!.undo)
        store.failWrites = false
        day.requestDelete(source)
        day.resolveDelete(true)
        assertTrue(store.rows.value.isEmpty())
        val restored = DayViewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }),
            store, source.date)
        val undo = restored.uiState.value.notice!!
        store.failWrites = true
        restored.resolveNotice(undo, true)
        assertTrue(store.rows.value.isEmpty())
        store.failWrites = false
        restored.resolveNotice(restored.uiState.value.notice!!, true)
        restored.resolveNotice(undo, true)
        assertEquals(listOf(source), store.rows.value)
        assertNull(restored.uiState.value.notice)
    }

    /** A newer edit must survive an old undo and an editor restored with stale contents. */
    @Test
    fun staleChangesCannotOverwriteANewerRecord() {
        val editor = PlannerEditorViewModel(SavedStateHandle(), store)
        val day = DayViewModel(SavedStateHandle(), store, source.date)
        day.toggleDone(source.id)
        val reopened = store.rows.value.single()
        assertFalse(reopened.done)
        editor.open(source.date, false, reopened)
        editor.change { it.copy(title = "My changes") }
        val newer = reopened.copy(title = "Updated")
        store.rows.value = listOf(newer)
        day.resolveNotice(day.uiState.value.notice!!, true)
        assertEquals(newer, store.rows.value.single())
        editor.save { fail("A stale edit was acknowledged") }
        assertTrue(editor.uiState.value!!.conflict)
        editor.save(day::savedPlan)
        assertEquals(listOf("Updated", "My changes"), store.rows.value.map { it.title })
    }

    /** New York skips 02:30 in March. Untimed tasks remain valid and elapsed time omits the gap. */
    @Test
    fun missingTimesRejectActivitiesAndDeadlines() {
        val draft = PlannerDraft("spring", LocalDate.of(2026, 3, 8), "Trip",
            start = LocalTime.of(2, 30), end = LocalTime.of(3, 30), zoneId = "America/New_York")
        assertNull(draft.itemOrNull())
        assertNull(draft.copy(timed = false, hasDue = true).itemOrNull())
        assertNull(draft.copy(start = LocalTime.of(1, 30), end = draft.start).itemOrNull())
        assertNotNull(draft.copy(timed = false).itemOrNull())
        assertEquals(60L, draft.copy(start = LocalTime.of(1, 30)).elapsedMinutes())
    }

    /** Distinguish the two 01:15 intervals, reject reversed instants and recheck after a date edit. */
    @Test
    fun repeatedHourRequiresBothExplicitOffsets() {
        val date = LocalDate.of(2026, 11, 1)
        val slot = PlannerDraft("fall", date, "Trip", start = LocalTime.of(1, 15),
            end = LocalTime.of(1, 45), zoneId = "America/New_York")
        assertNull(slot.itemOrNull())
        assertNull(slot.copy(startOffset = -14400).itemOrNull())
        assertNull(slot.copy(startOffset = -18000, endOffset = -14400).itemOrNull())
        val early = slot.copy(startOffset = -14400, endOffset = -14400).itemOrNull()!!
        val late = slot.copy(id = "later", startOffset = -18000, endOffset = -18000).itemOrNull()!!
        assertFalse(early.overlaps(late))
        assertEquals(90L, slot.copy(startOffset = -14400, endOffset = -18000).elapsedMinutes())
        val editor = PlannerEditorViewModel(SavedStateHandle(), store) { ZoneId.of("UTC") }
        editor.open(date, true, late)
        assertEquals(late, editor.uiState.value!!.draft.itemOrNull())
        editor.change { it.copy(date = date.plusDays(1)) }
        assertNull(editor.uiState.value!!.draft.startOffset)
        assertNull(editor.uiState.value!!.draft.endOffset)
    }

    /** Reconstructs the two-phase editor from saved primitives while its discard prompt is open. */
    @Test
    fun editedMoveSurvivesRecreationAndBack() {
        val handle = SavedStateHandle()
        val editor = PlannerEditorViewModel(handle, store)
        editor.reschedule(source)
        val target = source.date.plusDays(2)
        editor.change { it.copy(date = target) }
        editor.requestClose()
        val restored = PlannerEditorViewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }),
            store)
        val session = restored.uiState.value!!
        assertTrue(session.confirmDiscard)
        assertEquals(EditorMode.Reschedule, session.mode)
        assertEquals(source, session.original)
        assertEquals(target, session.draft.date)
        restored.resolveDiscard(false)
        restored.save { assertEquals(source, it.before) }
        assertEquals(source.copy(date = target), store.rows.value.single())
    }

    /** The calendar, date fields and week swipes must agree on inclusive year boundaries. */
    @Test
    fun stopSwipesAtTheLimitsOfThePicker() {
        val day = DayViewModel(SavedStateHandle(), store, source.date)
        for (edge in listOf(LocalDate.of(1, 1, 1), LocalDate.of(9999, 12, 31))) {
            day.selectDate(edge)
            day.selectDate(edge.plusDays(if (edge.year == 1) -1 else 1))
            assertEquals(edge, day.uiState.value.date)
        }
    }

    /** A dismissed acknowledgement cannot later revert another operation on the same record. */
    @Test
    fun expiredOrReplacedUndoCannotBeUsed() {
        val day = DayViewModel(SavedStateHandle(), store, source.date)
        day.toggleDone(source.id)
        val old = day.uiState.value.notice!!
        day.toggleDone(source.id)
        day.resolveNotice(old, true)
        assertEquals(2, store.writes)
        val latest = day.uiState.value.notice!!
        day.resolveNotice(latest, false)
        day.resolveNotice(latest, true)
        assertEquals(2, store.writes)
        assertEquals(source, store.rows.value.single())
    }
}
