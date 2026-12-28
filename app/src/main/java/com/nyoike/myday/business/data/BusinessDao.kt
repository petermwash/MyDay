package com.nyoike.myday.business.data

import androidx.room.*
import com.nyoike.myday.business.model.*
import java.time.LocalDate
import java.time.Clock
import java.time.YearMonth
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * One ledger profile. The selection is local to this device and excluded from backups.
 * @property name Display name used in the switcher and reports.
 * @property selected True for exactly one profile after each committed selection.
 * @property id Stable identity retained when restoring on a new device.
 * @property currency Three-letter ISO code used by every row.
 * @property zone Business ZoneId, never recomputed from a travelling device.
 * @property stock True when stock valuation is enabled.
 */
@Entity(tableName = "business")
internal data class BusinessRow(
    @PrimaryKey val id: String, val currency: String, val zone: String, val stock: Boolean,
    @ColumnInfo(defaultValue = "'My business'") val name: String = "My business",
    @ColumnInfo(defaultValue = "1") val selected: Boolean = true,
) {
    /** Strip device-specific selection before comparing portable business records. */
    fun model() = Business(id, currency, zone, stock, name)
}

/**
 * Immutable SQLite representation of one command. Both foreign keys use restrictive
 * defaults so an obligation cannot disappear underneath a payment.
 * @property id Unique replay key generated when the editor opens.
 * @property book Owning business identity.
 * @property sequence Monotonic insertion order with possible gaps after cleanup for same-day operations and export.
 * @property day Business civil date as an epoch day.
 * @property kind Explicit event code, independent of enum order.
 * @property amount Face value in minor units.
 * @property note Purpose or correction reason.
 * @property category User-defined grouping label.
 * @property cash Optional immediate portion. Null on a split entry means full payment.
 * @property party Counterparty name, empty for an anonymous cash transaction.
 * @property due Optional inclusive deadline as an epoch day.
 * @property cost Matched cost of goods sold or returned in minor units.
 * @property coversFrom First coverage epoch day of an allocated expense, otherwise null.
 * @property coversTo Inclusive final epoch day of the same expense.
 * @property source Parent event of a refund, settlement or correction.
 */
@Entity(
    tableName = "ledger",
    indices = [Index(value = ["book", "sequence"], unique = true), Index("source"), Index("day")],
    foreignKeys = [
        ForeignKey(entity = BusinessRow::class, parentColumns = ["id"], childColumns = ["book"]),
        ForeignKey(entity = EventRow::class, parentColumns = ["id"], childColumns = ["source"]),
    ],
)
internal data class EventRow(
    @PrimaryKey val id: String, val book: String, val sequence: Int, val day: Long, val kind: String,
    val amount: Long, val note: String, val category: String, val cash: Long?, val party: String,
    val due: Long?, val cost: Long, val source: String?, val coversFrom: Long?, val coversTo: Long?,
) {
    /** Recovers local dates without a UTC conversion. Unknown event codes fail the whole read. */
    fun event() = Entry(id, LocalDate.ofEpochDay(day), EntryType.decode(kind), amount, note, category,
        cash, party, due?.let(LocalDate::ofEpochDay), cost, source, coversFrom?.let(LocalDate::ofEpochDay), coversTo?.let(LocalDate::ofEpochDay))
}

/**
 * Atomic relation returned by Room. Reorder children explicitly since SQL relations
 * do not promise insertion order.
 * @property profile Currency, time zone and stock settings for this ledger.
 * @property rows All retained transactions, including voided events.
 * @property costs Rent and debt terms read in the same transaction as their bills.
 * @property reports Completed reports in the same read transaction as their source entries.
 */
internal data class BookRow(
    @Embedded val profile: BusinessRow,
    @Relation(parentColumn = "id", entityColumn = "book") val rows: List<EventRow>,
    @Relation(parentColumn = "id", entityColumn = "book") val reports: List<MonthRow>,
    @Relation(parentColumn = "id", entityColumn = "book") val costs: List<CostRow>,
) {
    /** Converts a single consistent snapshot to the UI-independent domain representation. */
    fun ledger() = Ledger(profile.model(),
        rows.sortedBy { it.sequence }.map { it.event() }, reports.sortedBy { it.period }.map { it.record() },
        costs.sortedBy { it.id }.map { it.plan() })
}

/** Stores all profile values in the same row as the unique business identifier. */
private fun Business.row() = BusinessRow(id, currency, zone, stock, name)

/** Encodes this immutable event for [business] with its assigned append [index]. */
private fun Entry.row(business: Business, index: Int) = EventRow(id, business.id, index, date.toEpochDay(),
    type.code, amount, note, category, cash, party, due?.toEpochDay(), cost, source, coversFrom?.toEpochDay(), coversTo?.toEpochDay())

/**
 * Serializes setup, posting and restore through the same database write lock.
 * A race between two editors therefore sees a fresh balance before either can commit.
 */
@Dao
internal interface BusinessDao {
    /** Observes the profile and all linked events together. A new install has no business yet. */
    @Transaction
    @Query("SELECT * FROM business WHERE selected = 1")
    fun watch(): Flow<BookRow?>

    /** Reads current values inside a write transaction, independent of the last UI emission. */
    @Transaction
    @Query("SELECT * FROM business WHERE id = :id")
    suspend fun current(id: String): BookRow?

    /** Lightweight picker query. Journal invalidations never reload this list. */
    @Query("SELECT * FROM business ORDER BY name COLLATE NOCASE, id")
    fun profiles(): Flow<List<BusinessRow>>

    /** Workers enumerate identities, then process one snapshot at a time. */
    @Query("SELECT * FROM business ORDER BY selected DESC, id")
    suspend fun businesses(): List<BusinessRow>

    /** Switch both profiles in one SQL statement and leave selection intact on a stale ID. */
    @Query("UPDATE business SET selected = (id = :id) WHERE EXISTS (SELECT 1 FROM business WHERE id = :id)")
    suspend fun activate(id: String): Int

    /** Insert or stop one instruction while retaining its historical generated charges. */
    @Upsert
    suspend fun putCost(row: CostRow)

    /** Updates only the selected display name. The profile ID is immutable. */
    @Query("UPDATE business SET name = :name WHERE selected = 1 AND id = :id")
    suspend fun changeName(id: String, name: String): Int

    /** Keep the switcher unambiguous even when names differ only by case. */
    @Transaction
    suspend fun rename(expected: Business, name: String) {
        val profile = expected.copy(name = name.trim())
        ensure(businesses().none { it.id != expected.id && it.name.equals(profile.name, true) },
            "Choose a distinct name for this business.")
        ensure(changeName(expected.id, profile.name) == 1, "Select the business again.")
    }

    /** Inserts the profile before any dependent row. A conflict aborts the transaction. */
    @Insert
    suspend fun insertProfile(profile: BusinessRow)

    /** Appends a validated event with restrictive links to previously inserted rows. */
    @Insert
    suspend fun insertEvent(row: EventRow)

    /** A count could collide with an existing sequence when cleanup leaves gaps. */
    @Query("SELECT COALESCE(MAX(sequence), -1) + 1 FROM ledger WHERE book = :book")
    suspend fun nextSequence(book: String): Int

    /** Replace the report for this calendar key, leaving all other periods untouched. */
    @Upsert
    suspend fun putMonth(row: MonthRow)

    /** Removes one previously checked independent event, never a different business or planner row. */
    @Query("DELETE FROM ledger WHERE book = :book AND id = :id")
    suspend fun removeEvent(book: String, id: String): Int

    /** Accepts one setup exactly once, including retries after a lost acknowledgement. */
    @Transaction
    suspend fun setup(profile: BusinessRow) {
        val all = businesses()
        val existing = all.singleOrNull { it.id == profile.id }
        ensure(all.none { it.id != profile.id && it.name.equals(profile.name, true) },
            "Choose a distinct name for this business.")
        if (existing == null) insertProfile(profile)
        else ensure(existing.model() == profile.model(), "Business setup has changed. Reopen Business.")
        activate(profile.id)
    }

    /**
     * Compares command identities before validation. Replaying an identical event is
     * idempotent. A conflicting ID or an invalid backdated change cannot mutate history.
     */
    @Transaction
    suspend fun post(business: Business, event: Entry) {
        val local = current(business.id)
        val ledger = local?.ledger()
        if (ledger == null || !local.profile.selected || ledger.business != business) throw LedgerIssue("Reopen Business to reload setup.")
        val same = ledger.entries.find { it.id == event.id }
        if (same == event) return
        if (same != null) throw LedgerIssue("This entry was already saved with different details.")
        ledger.checkUnlocked(event)
        ledger.copy(entries = ledger.entries + event).validate()
        insertEvent(event.row(business, nextSequence(business.id)))
    }

    /**
     * Publishes calculations under a short write lock only if the full snapshot is
     * still current. A competing posting or review forces a fresh calculation.
     */
    @Transaction
    suspend fun publish(expected: Ledger, changes: List<MonthRecord>) {
        ensure(current(expected.business.id)?.ledger() == expected, "The ledger changed. Refresh this month and try again.")
        changes.forEach { putMonth(it.row(expected.business.id)) }
    }

    /**
     * Rechecks the verified backup and the business clock under the same lock as
     * deletion. The receipt is the last write. Cancellation or any failed insert
     * rolls back every removal, leaving the original review and rows intact.
     */
    @Transaction
    suspend fun prune(verified: Ledger, next: MonthRecord, clock: Clock) {
        val local = current(verified.business.id)?.takeIf { it.profile.selected }?.ledger()
        ensure(local == verified, "The backup no longer matches. Export a new backup and retry.")
        val prior = verified.record(next.period) ?: throw LedgerIssue("Review this period again.")
        val receipt = requireNotNull(next.receipt)
        val today = verified.today(clock)
        val rows = verified.removable(next.period)
        ensure(prior.closed && prior.receipt == null && next.report == prior.report &&
            prior.revision + 1 == next.revision && receipt.date == today &&
            receipt.keep in listOf(0, 3, 6, 12) &&
            next.period < YearMonth.from(today).minusMonths(receipt.keep.toLong()) &&
            rows.isNotEmpty() && rows.size == receipt.count && LedgerBackup.fingerprint(rows) == receipt.fingerprint,
            "The cleanup selection changed. Review the month and try again.")
        val id = verified.business.id
        rows.forEach { ensure(removeEvent(id, it.id) == 1, "Cleanup interrupted. Nothing was removed.") }
        putMonth(next.row(id))
    }

    /**
     * Recheck the entire reviewed journal before appending a batch. A worker may
     * operate on an inactive ledger. User commands also require active selection.
     * An interrupted instruction, installment or catch-up leaves no partial legs.
     */
    @Transaction
    suspend fun commitBatch(expected: Ledger, additions: List<Entry>, instruction: CostPlan?, automatic: Boolean) {
        val id = expected.business.id
        val local = current(id)
        ensure(local?.ledger() == expected && (automatic || local.profile.selected),
            "The ledger changed. Review the updated amounts.")
        instruction?.let { putCost(it.row(id)) }
        var sequence = nextSequence(id)
        for (entry in additions) insertEvent(entry.row(expected.business, sequence++))
    }

    /** Restores journal facts and review records as a single non-destructive transaction. */
    @Transaction
    suspend fun importLedger(incoming: Ledger) {
        val local = current(incoming.business.id)?.ledger()
        val changes = local.restoreChange(incoming)
        if (local == null) setup(incoming.business.row()) else activate(local.business.id)
        if (local == null || changes.records.none { change -> local.record(change.period)?.receipt != null }) {
            incoming.plans.forEach { putCost(it.row(incoming.business.id)) }
        }
        var sequence = nextSequence(incoming.business.id)
        changes.additions.forEach { insertEvent(it.row(incoming.business, sequence++)) }
        changes.records.forEach { putMonth(it.row(incoming.business.id)) }
    }
}

/**
 * Maps one consistent on-device history for the Business ViewModel. Heavy mapping
 * and replay happen off the main dispatcher. Each mutation is one Room transaction.
 * @property dao Database access shared with the application and isolated test fixtures.
 * @property clock Source of instants for rollover and the final retention check, injectable in tests.
 */
internal class RoomBusinessRepository(
    private val dao: BusinessDao, private val clock: Clock = Clock.systemUTC(),
) : BusinessRepository {
    /** Rejects inconsistent stored data instead of presenting a plausible but incorrect result. */
    override fun observe(): Flow<Ledger?> = dao.watch().map { it?.ledger() }.distinctUntilChanged()
        .map { it?.apply { validate() } }.flowOn(Dispatchers.Default)

    /** A separate profile stream avoids materializing other ledgers on the UI thread. */
    override fun profiles(): Flow<List<Business>> = dao.profiles().map { rows -> rows.map { it.model() } }
        .distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Reject an unknown identity without clearing the old selection. */
    override suspend fun select(id: String) = ensure(dao.activate(id) > 0, "Business unavailable. Refresh the list.")

    /** Validate the display name under the same lock as the uniqueness check. */
    override suspend fun rename(expected: Business, name: String) = dao.rename(expected, name)

    /** Commit an instruction and all currently due charges atomically, after validating the whole timeline. */
    override suspend fun schedule(expected: Ledger, plan: CostPlan) = withContext(Dispatchers.Default) {
        val today = expected.today(clock)
        val updated = expected.withInstruction(plan, today)
        val bills = updated.missingBills(today)
        bills.forEach(expected::checkUnlocked)
        updated.copy(entries = updated.entries + bills).validate()
        dao.commitBatch(expected, bills, plan, false)
    }

    /** Recompute the target before a confirmed payment to prevent double settlement after a competing write. */
    override suspend fun pay(expected: Ledger, installment: Installment) = withContext(Dispatchers.Default) {
        val today = expected.today(clock)
        ensure(installment in expected.installments(YearMonth.from(today)), "Review this month’s balance again.")
        val rows = installment.settlements(today)
        rows.forEach(expected::checkUnlocked)
        expected.copy(entries = expected.entries + rows).validate()
        dao.commitBatch(expected, rows, null, false)
    }

    /** Persists the confirmed setup without creating demo transactions. */
    override suspend fun create(business: Business) = dao.setup(business.row())

    /** Delegates the balance check and append to a single serialized transaction. */
    override suspend fun append(business: Business, entry: Entry) = dao.post(business, entry)

    /** Derives missed periods off the main thread before acquiring the publication lock. */
    override suspend fun consolidate() = withContext(Dispatchers.Default) {
        var failed: Exception? = null
        for (profile in dao.businesses()) {
            try {
                val previous = dao.current(profile.id)?.ledger() ?: continue
                val today = previous.today(clock)
                val bills = previous.missingBills(today)
                bills.forEach(previous::checkUnlocked)
                val ledger = if (bills.isEmpty()) previous else previous.copy(entries = previous.entries + bills)
                ledger.validate()
                if (bills.isNotEmpty()) dao.commitBatch(previous, bills, null, true)
                val changes = ledger.pendingMonths(today)
                if (changes.isNotEmpty()) dao.publish(ledger, changes)
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                failed = failure
            }
        }
        failed?.let { throw it }
        Unit
    }

    /** Reviews exactly the version presented to the user. No background caller closes a month. */
    override suspend fun review(expected: Ledger, period: YearMonth, close: Boolean) = withContext(Dispatchers.Default) {
        val change = expected.reviewChange(period, close, expected.today(clock))
        dao.publish(expected, listOf(change))
    }

    /** Reconcile outside the transaction, then compare the verified full snapshot again inside it. */
    override suspend fun clean(verified: Ledger, period: YearMonth, keep: Int) = withContext(Dispatchers.Default) {
        val change = verified.cleanupChange(period, keep, verified.today(clock))
        dao.prune(verified, change, clock)
    }

    /** Passes the decrypted snapshot to the non-destructive import transaction. */
    override suspend fun restore(ledger: Ledger) = dao.importLedger(ledger)
}
