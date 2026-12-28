package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.habits.HabitsViewModel
import com.nyoike.myday.habits.model.*
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Holds writes at a predictable suspension point to test state changes independently of SQLite timing. */
private class HabitFixture : HabitRepository {
    /** Emissions replay the most recent complete history on a read retry. */
    val rows = MutableStateFlow<List<Habit>>(emptyList())

    /** One optional barrier shared by mutation tests. */
    var wait: CompletableDeferred<Unit>? = null

    /** Simulates an unavailable local store during observation. */
    var readError = false

    /** Simulates a failed transaction before publication. */
    var writeError = false

    /** Counts subscriptions to catch accidental reloads at midnight. */
    var reads = 0

    /** Counts submitted commands even if the write fails or suspends. */
    var writes = 0

    /** Fails the first emission when requested, otherwise watches the in-memory list. */
    override fun observe(): Flow<List<Habit>> {
        reads++
        return if (readError) flow { throw IOException() } else rows
    }

    /** Adds a single test history after the gate opens, retaining prior observations across revisions. */
    override suspend fun revise(id: String, before: HabitRule?, after: HabitRule) {
        writes++
        wait?.await()
        if (writeError) throw IOException()
        val old = rows.value.singleOrNull()
        rows.value = listOf(Habit(id, old?.rules.orEmpty().filter { it.from < after.from } + after,
            old?.logs.orEmpty()))
    }

    /** Mirrors absolute replacement and clearing for the single parent used by these tests. */
    override suspend fun record(
        id: String, date: LocalDate, today: LocalDate, rule: HabitRule, before: CheckIn?, after: CheckIn?,
    ) {
        writes++
        wait?.await()
        if (writeError) throw IOException()
        val current = rows.value.single()
        rows.value = listOf(current.copy(logs = if (after == null) current.logs - date else current.logs + (date to after)))
    }
}

/** Covers retained drafts, asynchronous saves, failed observations and local clock transitions. */
class HabitsViewModelTest {
    /** ViewModel commands run immediately except at the explicit fixture barrier. */
    @get:Rule
    val dispatcher = MainDispatcherRule()

    /** Fixed boundary before a leap day. */
    private val today = LocalDate.of(2028, 2, 28)

    /** Creates an isolated controller without background scheduling noise. */
    private fun model(store: HabitFixture, saved: SavedStateHandle = SavedStateHandle()) =
        HabitsViewModel(saved, store, today, Dispatchers.Unconfined)

    /** Dirty fields, destination and ID survive recreation. Failure retains a draft and retry saves it once. */
    @Test
    fun restoreFailedSaveAndRetryOnlyOnce() {
        val saved = SavedStateHandle()
        val store = HabitFixture()
        val first = model(store, saved)
        first.navigate(true)
        first.edit(today)
        first.save { fail() }
        assertNotNull(first.uiState.value.editor!!.error)
        first.change { it.copy(name = "Read", target = "10", unit = "pages") }
        val draft = first.uiState.value.editor!!.draft
        first.close()
        val second = model(store, saved)
        assertTrue(second.uiState.value.open)
        assertTrue(second.uiState.value.editor!!.discard)
        second.discard(false)
        store.writeError = true
        second.save { fail() }
        assertEquals(draft, second.uiState.value.editor!!.draft)
        assertNotNull(second.uiState.value.editor!!.error)
        store.writeError = false
        store.wait = CompletableDeferred()
        var reveals = 0
        repeat(2) { second.save { reveals++ } }
        second.close()
        assertTrue(second.uiState.value.editor!!.saving)
        assertEquals(2, store.writes)
        store.wait!!.complete(Unit)
        assertNull(second.uiState.value.editor)
        assertEquals(1, reveals)
        assertEquals(draft.id, store.rows.value.single().id)
    }

    /** Failed reads are retryable. Rapid taps submit one total. Unfinished today only breaks a run tomorrow. */
    @Test
    fun retryCheckInAndMidnightShareOneObservation() {
        val store = HabitFixture().apply {
            readError = true
            rows.value = listOf(Habit("id", listOf(HabitRule(today, "Walk")), emptyMap()))
        }
        val vm = model(store)
        assertTrue(vm.uiState.value.failed)
        store.readError = false
        vm.reload()
        val day = vm.uiState.value.due(today).single()
        val future = vm.uiState.value.due(today.plusDays(1)).single()
        vm.record(future, CheckIn(1))
        assertEquals(0, store.writes)
        store.writeError = true
        vm.record(day, day.complete())
        assertNotNull(vm.uiState.value.error)
        assertNull(vm.uiState.value.due(today).single().log)
        store.writeError = false
        store.wait = CompletableDeferred()
        repeat(2) { vm.record(day, day.complete()) }
        assertEquals(setOf("id"), vm.uiState.value.pending)
        assertEquals(2, store.writes)
        store.wait!!.complete(Unit)
        assertTrue(vm.uiState.value.pending.isEmpty())
        assertNull(vm.uiState.value.error)
        vm.updateToday(today.plusDays(1))
        assertEquals(Streaks(1, 1), vm.uiState.value.streaks["id"])
        vm.updateToday(today.plusDays(2))
        assertEquals(Streaks(0, 1), vm.uiState.value.streaks["id"])
        assertEquals(2, store.reads)
    }

    /** Pause from the next safe date, resume later and keep the old day correctable under its original goal. */
    @Test
    fun pausedRevisionStartsAfterProtectedEntry() {
        val store = HabitFixture()
        val history = Habit("id", listOf(HabitRule(today, "Walk")), mapOf(today to CheckIn(1)))
        store.rows.value = listOf(history)
        val vm = model(store)
        val tomorrow = today.plusDays(1)
        vm.edit(today, history)
        assertEquals(tomorrow, vm.uiState.value.editor!!.draft.from)
        vm.change { it.copy(from = today, mode = HabitMode.Paused) }
        vm.save { fail() }
        assertNotNull(vm.uiState.value.editor!!.error)
        vm.change { it.copy(from = tomorrow) }
        vm.save { fail() }
        assertTrue(vm.uiState.value.due(tomorrow).isEmpty())
        val resumed = tomorrow.plusDays(2)
        vm.edit(resumed, vm.uiState.value.habits.single())
        vm.change { it.copy(mode = HabitMode.Active, target = "5") }
        vm.save { fail() }
        assertEquals(5, vm.uiState.value.due(resumed).single().rule.target)
        assertEquals(Outcome.Met, vm.uiState.value.due(today).single().outcome)
    }

    /** Restored numeric edits retain the original civil date, permit discard and survive a rejected write. */
    @Test
    fun correctionStaysPinnedAcrossMidnightAndSaveFailure() {
        val store = HabitFixture()
        val saved = SavedStateHandle()
        store.rows.value = listOf(Habit("read", listOf(HabitRule(today, "Read", target = 10)), emptyMap()))
        val first = model(store, saved)
        val original = first.uiState.value.due(today).single()
        first.adjust(original)
        first.enterTotal("12")
        first.enterTotal("12.5")
        first.closeAdjustment()
        val second = model(store, saved)
        second.updateToday(today.plusDays(1))
        assertTrue(second.uiState.value.adjustment!!.discard)
        second.discardAdjustment(false)
        assertEquals("12", second.uiState.value.adjustment!!.text)
        store.writeError = true
        second.record(original, CheckIn(12))
        assertNotNull(second.uiState.value.adjustment!!.error)
        store.writeError = false
        second.record(original, CheckIn(12))
        assertNull(second.uiState.value.adjustment)
        assertEquals(mapOf(today to CheckIn(12)), store.rows.value.single().logs)
        assertEquals(Streaks(1, 1), second.uiState.value.streaks["read"])
        second.adjust(second.uiState.value.due(today).single())
        second.enterTotal("3")
        second.closeAdjustment()
        second.discardAdjustment(true)
        assertNull(second.uiState.value.adjustment)
        assertEquals(2, store.writes)
    }
}
