package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.PlannerEditorViewModel
import com.nyoike.myday.day.model.PlanItem
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Verifies persistence handoffs that are difficult to time deterministically on a device. */
class PlannerPersistenceTest {
    /** Runs pending ViewModel work as each test releases the store's barrier. */
    @get:Rule
    val dispatcher = MainDispatcherRule()

    /** Isolated fake with independently controllable read and write failures. */
    private val store = PlannerFixture()

    /** Fixed local date chosen to cross a year boundary during rollover. */
    private val today = LocalDate.of(2028, 12, 31)

    /**
     * Delays a real submission, rejects a duplicate, then simulates a failed commit.
     * The form stays editable with the same ID, name and notes. Only a successful retry
     * may change navigation and dismiss the form.
     */
    @Test
    fun rejectedSaveKeepsDraftAndRetryRevealsOneRow() {
        val navigation = SavedStateHandle()
        val day = DayViewModel(navigation, store, today)
        val saved = SavedStateHandle()
        val editor = PlannerEditorViewModel(saved, store)
        val future = today.plusDays(90)
        editor.open(future, true)
        editor.change { it.copy(title = "Supplies", notes = "Before work", timed = false) }
        val original = editor.uiState.value!!.draft
        store.failWrites = true
        val gate = CompletableDeferred<Unit>()
        store.gate = gate
        editor.save(day::savedPlan)
        editor.save(day::savedPlan)
        editor.requestClose()
        editor.change { it.copy(title = "Too late") }
        assertTrue(editor.uiState.value!!.saving)
        assertEquals(1, store.writes)
        assertEquals(original, editor.uiState.value!!.draft)
        val restored = PlannerEditorViewModel(saved, store).uiState.value!!
        assertFalse(restored.saving)
        assertEquals(original, restored.draft)
        gate.complete(Unit)
        assertTrue(editor.uiState.value!!.saveFailed)
        assertNull(day.uiState.value.date)
        assertTrue(store.rows.value.isEmpty())
        store.failWrites = false
        editor.save(day::savedPlan)
        assertNull(editor.uiState.value)
        assertEquals(future, day.uiState.value.date)
        assertEquals(original.id, day.uiState.value.selectedId)
        assertEquals(original.itemOrNull(), day.uiState.value.items.single())
        assertEquals(2, store.writes)
        assertEquals(setOf("date", "selection", "surface", "morning", "dark", "notice", "deleting"), navigation.keys())
        val restoredNavigation = SavedStateHandle(navigation.keys().associateWith { navigation.get<Any>(it) })
        val recreated = DayViewModel(restoredNavigation, store, today)
        assertEquals(day.uiState.value, recreated.uiState.value)
    }

    /** Retry observes committed content after an outage. A failed checkbox never lies about completion. */
    @Test
    fun failedReadAndCompletionHaveIndependentRecovery() {
        val task = PlanItem("shop", today, "Shop")
        store.rows.value = listOf(task)
        store.failReads = true
        val day = DayViewModel(SavedStateHandle(), store, today)
        assertTrue(day.uiState.value.loadFailed)
        assertFalse(day.uiState.value.loading)
        store.failReads = false
        day.reload()
        assertFalse(day.uiState.value.loadFailed)
        assertEquals(task, day.uiState.value.items.single())
        store.failWrites = true
        day.toggleDone(task.id)
        assertTrue(day.uiState.value.completionFailed)
        assertFalse(day.uiState.value.items.single().done)
        assertTrue(day.uiState.value.pending.isEmpty())
        store.failWrites = false
        day.toggleDone(task.id)
        assertFalse(day.uiState.value.completionFailed)
        assertTrue(day.uiState.value.items.single().done)
    }

    /** Clock samples and period changes must not query SQLite again until the observed day changes. */
    @Test
    fun onlyDateChangesMoveTheRoomWindow() {
        val day = DayViewModel(SavedStateHandle(), store, today)
        val tomorrow = today.plusDays(1)
        val pinned = today.plusDays(90)
        repeat(60) { day.updateToday(today) }
        day.setDark(true)
        day.setMorning(false)
        day.updateToday(tomorrow)
        day.selectDate(pinned)
        day.updateToday(tomorrow.plusDays(1))
        day.selectDate(pinned)
        day.followNow()
        assertEquals(listOf(today, tomorrow, pinned, tomorrow.plusDays(1)), store.windows)
    }
}
