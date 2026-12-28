package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.business.BusinessPage
import com.nyoike.myday.business.BusinessViewModel
import com.nyoike.myday.business.data.LedgerFiles
import com.nyoike.myday.business.model.*
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Controllable repository and fake document provider for controller-only failure and cancellation scenarios. */
private class BusinessFixture : BusinessRepository, LedgerFiles {
    /** The sole committed snapshot is replayed immediately to new subscribers. */
    val book = MutableStateFlow<Ledger?>(null)

    /** Counts write calls to detect double submissions while the save is suspended. */
    var posts = 0

    /** Counts Room subscriptions so a midnight change cannot cause a reload. */
    var reads = 0

    /** Simulates a stalled local write. */
    var gate: CompletableDeferred<Unit>? = null

    /** Fails the next write or file operation until reset by the test. */
    var fail = false

    /** A simulated database can record each explicit cleanup invocation for the controller test. */
    var cleanups = 0

    /** No worker is needed for the single-day controller fixture. */
    override suspend fun consolidate() = Unit

    /** Review transactions are exercised against a real file in the shared Android suite. */
    override suspend fun review(expected: Ledger, period: java.time.YearMonth, close: Boolean) = Unit

    /** Count confirmed operations without touching the supplied in-memory ledger. */
    override suspend fun clean(verified: Ledger, period: java.time.YearMonth, keep: Int) { cleanups++ }

    /** Only a successful fake write creates a restorable snapshot. */
    var backup: Ledger? = null

    /** Simulates a lost database connection before setup is known. */
    var failRead = false

    /** A failed read is deliberately distinct from an empty profile. */
    override fun observe(): Flow<Ledger?> {
        reads++
        return if (failRead) flow { throw IOException() } else book
    }

    /** The fake exposes just the active fixture for the switcher. */
    override fun profiles(): Flow<List<Business>> = book.map { listOfNotNull(it?.business) }

    /** Only the real Room fixture exercises durable selection. */
    override suspend fun select(id: String) = Unit

    /** Apply a name change without posting a financial command. */
    override suspend fun rename(expected: Business, name: String) {
        book.value = book.value?.copy(business = expected.copy(name = name.trim()))
    }

    /** Hold generated charges for repository tests and expose just the saved instruction here. */
    override suspend fun schedule(expected: Ledger, plan: CostPlan) {
        book.value = expected.copy(plans = listOf(plan))
    }

    /** Installment settlement is covered using the transactional Room fixture. */
    override suspend fun pay(expected: Ledger, installment: Installment) = Unit

    /** Publishes the confirmed profile for the currently attached controller. */
    override suspend fun create(business: Business) {
        book.value = Ledger(business)
    }

    /** Waits at a controlled barrier before acknowledging or rejecting one validated posting. */
    override suspend fun append(business: Business, entry: Entry) {
        posts++
        gate?.await()
        if (fail) throw IOException()
        val current = requireNotNull(book.value)
        book.value = current.copy(entries = current.entries + entry).also { it.validate() }
    }

    /** Replaces an empty test fixture only after the controller obtains explicit confirmation. */
    override suspend fun restore(ledger: Ledger) {
        if (fail) throw IOException()
        book.value = ledger
    }

    /** Represents a provider error during export without ever writing a real private file. */
    override suspend fun export(uri: String, ledger: Ledger, password: CharArray) {
        if (fail) throw IOException()
        backup = ledger
    }

    /** No real report leaves the fixture during controller tests. */
    override suspend fun writeReport(uri: String, text: String) = Unit

    /** Delivers the previous in-memory snapshot without accessing a real file provider. */
    override suspend fun read(uri: String, password: CharArray): Ledger = requireNotNull(backup)
}

/** Tests the independent business clock, recoverable commands and two-stage restore decision. */
class BusinessViewModelTest {
    /** Uses immediate execution except for the explicit save barrier. */
    @get:Rule
    val dispatcher = MainDispatcherRule()

    /** One minute before midnight in Nairobi on December 31. */
    private val before = Instant.parse("2026-12-31T20:59:00Z")

    /** Supplies an independent restoration registry and deterministic report dispatcher. */
    private fun model(store: BusinessFixture, saved: SavedStateHandle = SavedStateHandle()) =
        BusinessViewModel(saved, store, store, before, Dispatchers.Unconfined)

    /** Repeated minutes and date browsing reuse one observation. A fresh opening follows the business day. */
    @Test
    fun businessClockRollsIndependentlyAndRespectsPinning() {
        val store = BusinessFixture()
        val vm = model(store)
        assertEquals(0, store.reads)
        vm.navigate(true)
        vm.start()
        val last = LocalDate.of(2026, 12, 31)
        assertEquals(last, vm.uiState.value.date)
        vm.tick(before.plusSeconds(60))
        assertEquals(last.plusDays(1), vm.uiState.value.date)
        vm.choose(last)
        vm.tick(before.plusSeconds(86_460))
        assertEquals(last, vm.uiState.value.date)
        assertEquals(last.plusDays(2), vm.uiState.value.today)
        assertEquals(1, store.reads)
        vm.navigate(false)
        assertNull(vm.uiState.value.ledger)
        vm.navigate(true)
        assertEquals(last.plusDays(2), vm.uiState.value.date)
    }

    /** A future expense allocation is a projection. A void must start from a past day or the actual history. */
    @Test
    fun futureCoverageCannotVoidAnEarlierBill() {
        val store = BusinessFixture()
        val vm = model(store)
        vm.navigate(true)
        vm.start()
        val today = vm.uiState.value.today
        val tomorrow = today.plusDays(1)
        vm.begin(EntryType.Expense)
        vm.change { it.copy(note = "Rent", amount = "500", from = today, through = tomorrow) }
        vm.save()
        vm.choose(tomorrow)
        val rent = vm.uiState.value.report!!.active.single()
        vm.begin(EntryType.Void, rent)
        assertNull(vm.uiState.value.editor)
        vm.page(BusinessPage.History)
        vm.begin(EntryType.Void, rent)
        assertEquals(today, vm.uiState.value.editor!!.draft.date)
    }

    /** Recreating a dirty draft preserves its identity. A suspended retry locks further save and close attempts. */
    @Test
    fun failedPostingKeepsDraftAndPreventsDoubleSave() {
        val store = BusinessFixture()
        val saved = SavedStateHandle()
        val first = model(store, saved)
        first.navigate(true)
        first.start()
        first.begin(EntryType.Income)
        first.change { it.copy(amount = "1000", note = "Design") }
        first.closeEditor()
        val vm = model(store, saved)
        assertTrue(vm.uiState.value.editor!!.discard)
        vm.discard(false)
        val draft = vm.uiState.value.editor!!.draft
        store.fail = true
        vm.save()
        assertNotNull(vm.uiState.value.editor!!.error)
        assertEquals(draft, vm.uiState.value.editor!!.draft)
        store.fail = false
        store.gate = CompletableDeferred()
        repeat(2) { vm.save() }
        vm.closeEditor()
        assertTrue(vm.uiState.value.busy)
        assertEquals(2, store.posts)
        store.gate!!.complete(Unit)
        assertNull(vm.uiState.value.editor)
        assertEquals(draft.id, store.book.value!!.entries.single().id)
        assertEquals(100_000L, vm.uiState.value.report!!.profit)
        vm.page(BusinessPage.History)
        vm.search("DESIGN")
        assertEquals(1, vm.uiState.value.history().size)
        vm.search("Unrelated")
        assertTrue(vm.uiState.value.history().isEmpty())
    }

    /** No failed read may offer a blank ledger. Recovery validates both time zone and currency. */
    @Test
    fun failedReadAndInvalidSetupAreRecoverable() {
        val store = BusinessFixture().apply { failRead = true }
        val vm = model(store)
        vm.navigate(true)
        assertTrue(vm.uiState.value.failed)
        vm.start()
        assertNull(store.book.value)
        store.failRead = false
        vm.reload()
        vm.configure { it.copy(zone = "No/SuchCity") }
        vm.start()
        assertNotNull(vm.uiState.value.message)
        vm.configure { it.copy(zone = "Africa/Nairobi", currency = "kes") }
        vm.start()
        assertEquals("KES", store.book.value!!.business.currency)
    }

    /** Cleanup fails closed on a stale file, a wrong revision, a failed read or missing confirmation. */
    @Test
    fun cleanupRequiresExactBackupAndFreshConfirmation() {
        val store = BusinessFixture()
        val day = LocalDate.of(2026, 11, 1)
        val period = java.time.YearMonth.from(day)
        val book = Ledger(SetupDraft().profile(), listOf(Entry("s", day, EntryType.Income, 1000, "Repair")))
        val closed = book.copy(months = listOf(MonthRecord(book.computeMonth(period), 3, true)))
        store.book.value = closed
        val vm = model(store)
        vm.navigate(true)
        vm.page(BusinessPage.Month)
        vm.choose(day)
        assertEquals(1, vm.uiState.value.month!!.eligible)
        val request = com.nyoike.myday.business.CleanupRequest(period, 3, 0, 1)
        vm.document("test", true, request)
        vm.transfer("unconfirmed".toCharArray())
        assertEquals(0, store.cleanups)
        val chars = "bad file".toCharArray()
        vm.transfer(chars, true)
        assertTrue(chars.all { it == ' ' })
        assertNotNull(vm.uiState.value.transfer!!.error)
        store.backup = book
        vm.transfer("mismatched file".toCharArray(), true)
        store.backup = closed
        vm.document("test", true, request.copy(revision = 2))
        vm.transfer("old report".toCharArray(), true)
        assertEquals(0, store.cleanups)
        vm.document("test", true, request)
        vm.transfer("verified backup".toCharArray(), true)
        assertEquals(1, store.cleanups)
        assertNull(vm.uiState.value.transfer)
    }

    /** Export failure keeps local data. Reading a backup alone is insufficient to trigger a restore. */
    @Test
    fun backupIsExplicitAndPassphraseBuffersAreCleared() {
        val store = BusinessFixture()
        val vm = model(store)
        vm.navigate(true)
        vm.start()
        val current = store.book.value
        vm.document("test", false)
        store.fail = true
        val password = "fixture phrase".toCharArray()
        vm.transfer(password)
        assertTrue(password.all { it == ' ' })
        assertNotNull(vm.uiState.value.transfer!!.error)
        assertEquals(current, store.book.value)
        store.fail = false
        vm.transfer("fixture phrase".toCharArray())
        assertEquals(current, store.backup)
        store.book.value = null
        vm.document("test", true)
        vm.transfer("fixture phrase".toCharArray())
        assertEquals(current, vm.uiState.value.transfer!!.review)
        assertNull(store.book.value)
        vm.restore()
        assertEquals(current, store.book.value)
        assertNull(vm.uiState.value.transfer)
    }

    /** A reviewed loan survives recreation, while switching snapshots can never carry the draft into another book. */
    @Test
    fun reviewedLoanBelongsOnlyToItsOriginalBusiness() {
        val store = BusinessFixture()
        val saved = SavedStateHandle()
        val first = model(store, saved)
        first.navigate(true)
        first.start()
        first.page(BusinessPage.Costs)
        first.beginCost(true)
        first.changeCost(requireNotNull(first.uiState.value.cost).draft.copy(
            label = "Equipment", amount = "10000", rate = "12", months = "4", payment = "3000"))
        first.saveCost()
        val draft = requireNotNull(first.uiState.value.cost)
        assertEquals(10_000L, draft.preview!!.interest(1_000_000))
        assertTrue(store.book.value!!.plans.isEmpty())
        val recreated = model(store, SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
        assertEquals(draft, recreated.uiState.value.cost)
        recreated.closeCost()
        assertTrue(recreated.uiState.value.cost!!.discard)
        recreated.discardCost(false)
        store.book.value = Ledger(SetupDraft(name = "Different").profile())
        val active = recreated.uiState.value
        assertNull(active.cost)
        assertEquals(BusinessPage.Daily, active.page)
        assertEquals("Different", active.ledger?.business?.name)
        recreated.saveCost()
        assertTrue(store.book.value!!.plans.isEmpty())
    }
}
