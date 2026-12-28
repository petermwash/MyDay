package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.day.DaySurface
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.PlannerEditorViewModel
import com.nyoike.myday.day.hit
import com.nyoike.myday.day.model.*
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

/** Verifies that date clipping, angular geometry and both ViewModels agree about item identity. */
class PlannerTest {
    /** Controls the main-thread scopes used by both injected ViewModels. */
    @get:org.junit.Rule
    val dispatcher = MainDispatcherRule()

    /** Fresh independent records and failure controls for each scenario. */
    private val store = PlannerFixture()

    /** Leap day both exercises rollover and makes accidental reliance on today visible. */
    private val day = LocalDate.of(2028, 2, 29)

    /** Builds a test interval on the focus track with an optional overnight end. */
    private fun block(id: String, from: String, until: String, overnight: Boolean = false): PlanItem =
        PlanItem(id, day, "Shared title", activity = ActivitySlot(
            LocalTime.parse(from), LocalTime.parse(until), overnight, Track.Focus,
        ))

    /** A 30-minute meeting across noon produces two quarter-hour arcs with one original ID. */
    @Test
    fun noonIsExclusiveAndBothArcsKeepTheirIdentity() {
        val meeting = block("a", "11:45", "12:15")
        val am = listOf(meeting).arcs(day, true).single()
        val pm = listOf(meeting).arcs(day, false).single()
        assertSame(meeting, am.item)
        assertSame(meeting, pm.item)
        assertEquals(352.5f, am.startDegrees)
        assertEquals(0f, pm.startDegrees)
        assertEquals(7.5f, am.sweepDegrees)
        assertEquals(7.5f, pm.sweepDegrees)
        assertTrue(listOf(block("b", "08:00", "12:00")).arcs(day, false).isEmpty())
    }

    /** The last minute of a night belongs to the first day, and an exact midnight end creates no ghost. */
    @Test
    fun midnightAndMonthBoundaryKeepOnlyPositiveSegments() {
        val overnight = block("night", "23:30", "00:30", true)
        val items = listOf(overnight, block("finish", "23:59", "00:00", true))
        val next = day.plusDays(1)
        assertEquals(listOf(overnight), items.agenda(next))
        assertEquals(15f, items.arcs(next, true).single().sweepDegrees)
        assertEquals(listOf(15f, 0.5f), items.arcs(day, false).map { it.sweepDegrees })
        assertTrue(items.arcs(next, false).isEmpty())
        assertTrue(items.agenda(day.minusDays(1)).isEmpty())
    }

    /** Touching boundaries reuse space. Two simultaneous events with the same title remain tappable. */
    @Test
    fun concurrentTracksReuseLanesAndHaveIndependentHits() {
        val a = block("a", "02:00", "04:00")
        val b = block("b", "02:45", "03:45")
        val c = block("c", "04:00", "05:00")
        val arcs = listOf(a, b, c).arcs(day, true)
        assertEquals(listOf(2, 2, 1), arcs.map { it.lanes })
        assertEquals("a", arcs.hit(0.362f, 0f))
        assertEquals("b", arcs.hit(0.382f, 0f))
        assertNull(arcs.hit(0f, 0f))
        assertTrue(a.overlaps(b))
        assertFalse(a.overlaps(a))
        assertFalse(a.overlaps(c))
    }

    /** Exhausts the quarter-hour ribbon, including its clamps and an arbitrary minute duration. */
    @Test
    fun snappingRetainsDurationAndMidnightIntent() {
        val draft = PlannerDraft("block", day, "Study", end = LocalTime.of(10, 17))
        for (quarter in -1..96) {
            val shifted = draft.movedTo(quarter)
            assertEquals(77, shifted.minutes())
            assertEquals(quarter.coerceIn(0, 95) * 15, shifted.start.toSecondOfDay() / 60)
            assertEquals(shifted.start > shifted.end, shifted.nextDay)
        }
        val invalid = draft.copy(end = draft.start)
        assertNull(invalid.itemOrNull())
        assertNull(draft.copy(nextDay = true).itemOrNull())
        val allDay = invalid.copy(nextDay = true).itemOrNull()!!
        assertEquals(360f, listOf(allDay).arcs(day, false).single().sweepDegrees)
    }

    /** Rejects invalid input, restores a dirty form and tests both decisions in the discard prompt. */
    @Test
    fun invalidSaveAndCancelledDiscardPreserveEveryField() {
        val handle = SavedStateHandle()
        val editor = PlannerEditorViewModel(handle, store)
        editor.open(day, true)
        editor.save { fail("Blank title was submitted") }
        assertTrue(editor.uiState.value!!.attempted)
        editor.change { it.copy(title = "Night", start = LocalTime.of(23, 55), end = LocalTime.of(0, 5)) }
        editor.save { fail("Implicit overnight interval was submitted") }
        editor.requestClose()
        assertTrue(editor.uiState.value!!.confirmDiscard)
        val restored = PlannerEditorViewModel(handle, store)
        restored.resolveDiscard(false)
        assertEquals("Night", restored.uiState.value!!.draft.title)
        restored.requestClose()
        restored.resolveDiscard(true)
        assertNull(restored.uiState.value)
    }

    /** Simulates a double submission, same-size edit and a completion made on the continuation day. */
    @Test
    fun savingUpdatesTheSharedSnapshotBeforeTheEditorDisappears() {
        val editor = PlannerEditorViewModel(SavedStateHandle(), store)
        val owner = DayViewModel(SavedStateHandle(), store)
        editor.open(day, false)
        editor.change { it.copy(title = "Night", start = LocalTime.of(23, 0), end = LocalTime.of(1, 0), nextDay = true) }
        var saves = 0
        repeat(2) {
            editor.save {
                assertNotNull(editor.uiState.value)
                owner.savedPlan(it)
                saves++
            }
        }
        assertEquals(1, saves)
        val item = owner.uiState.value.items.single()
        assertEquals(item.id, owner.uiState.value.selectedId)
        assertEquals(false, owner.uiState.value.morning)
        owner.selectDate(day.plusDays(1))
        owner.toggleDone(item.id)
        assertTrue(owner.uiState.value.items.arcs(day, false).single().item.done)
        editor.open(day.plusDays(1), true, owner.uiState.value.items.single())
        editor.change { it.copy(start = LocalTime.of(22, 0)) }
        editor.save(owner::savedPlan)
        val state = owner.uiState.value
        assertEquals(item.id, state.items.single().id)
        assertEquals(300f, state.items.arcs(day, false).single().startDegrees)
        assertTrue(state.items.single().done)
        assertEquals(day, state.date)
    }

    /** Due and anytime tasks must appear once, in agenda order, without an artificial time block. */
    @Test
    fun tasksDoNotBorrowTimeFromAnActivityDraft() {
        val owner = DayViewModel(SavedStateHandle(), store)
        val anytime = PlannerDraft("a", day, "Shop", timed = false, nextDay = true)
        val due = anytime.copy(id = "b", hasDue = true)
        store.rows.value = listOf(anytime.itemOrNull()!!, due.itemOrNull()!!)
        owner.reveal(store.rows.value.last())
        val state = owner.uiState.value
        assertEquals(DaySurface.Details, state.surface)
        assertEquals(listOf("b", "a"), state.items.agenda(day).map { it.id })
        assertTrue(state.items.arcs(day, true).isEmpty())
        assertTrue(state.items.arcs(day, false).isEmpty())
        assertTrue(state.items.agenda(day.plusDays(1)).isEmpty())
        assertNull(state.items.first().due)
        assertEquals(due.start, state.items.last().due)
    }
}
