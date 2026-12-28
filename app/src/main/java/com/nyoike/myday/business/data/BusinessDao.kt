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

/**
 * Setup for the single private ledger. The DAO admits only one profile.
 * @property id Stable identity retained when restoring on a new device.
 * @property currency Three-letter ISO code used by every row.
 * @property zone Business ZoneId, never recomputed from a travelling device.
 * @property stock True when stock valuation is enabled.
 */
@Entity(tableName = "business")
internal data class BusinessRow(@PrimaryKey val id: String, val currency: String, val zone: String, val stock: Boolean)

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
 * @property reports Completed reports in the same read transaction as their source entries.
 */
internal data class BookRow(
    @Embedded val profile: BusinessRow,
    @Relation(parentColumn = "id", entityColumn = "book") val rows: List<EventRow>,
    @Relation(parentColumn = "id", entityColumn = "book") val reports: List<MonthRow>,
) {
    /** Converts a single consistent snapshot to the UI-independent domain representation. */
    fun ledger() = Ledger(Business(profile.id, profile.currency, profile.zone, profile.stock),
        rows.sortedBy { it.sequence }.map { it.event() }, reports.sortedBy { it.period }.map { it.record() })
}

/** Stores all profile values in the same row as the unique business identifier. */
private fun Business.row() = BusinessRow(id, currency, zone, stock)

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
    @Query("SELECT * FROM business LIMIT 1")
    fun watch(): Flow<BookRow?>

    /** Reads current values inside a write transaction, independent of the last UI emission. */
    @Transaction
    @Query("SELECT * FROM business LIMIT 1")
    suspend fun current(): BookRow?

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
        val existing = current()?.profile
        if (existing == null) insertProfile(profile)
        else if (existing != profile) throw LedgerIssue("Business setup has changed. Reopen Business.")
    }

    /**
     * Compares command identities before validation. Replaying an identical event is
     * idempotent. A conflicting ID or an invalid backdated change cannot mutate history.
     */
    @Transaction
    suspend fun post(business: Business, event: Entry) {
        val ledger = current()?.ledger()
        if (ledger == null || ledger.business != business) throw LedgerIssue("Reopen Business to reload setup.")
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
        ensure(current()?.ledger() == expected, "The ledger changed. Refresh this month and try again.")
        changes.forEach { putMonth(it.row(expected.business.id)) }
    }

    /**
     * Rechecks the verified backup and the business clock under the same lock as
     * deletion. The receipt is the last write. Cancellation or any failed insert
     * rolls back every removal, leaving the original review and rows intact.
     */
    @Transaction
    suspend fun prune(verified: Ledger, next: MonthRecord, clock: Clock) {
        val local = current()?.ledger()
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

    /** Restores journal facts and review records as a single non-destructive transaction. */
    @Transaction
    suspend fun importLedger(incoming: Ledger) {
        val local = current()?.ledger()
        val changes = local.restoreChange(incoming)
        if (local == null) insertProfile(incoming.business.row())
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
    override fun observe(): Flow<Ledger?> = dao.watch().map { it?.ledger()?.apply { validate() } }
        .flowOn(Dispatchers.Default)

    /** Persists the confirmed setup without creating demo transactions. */
    override suspend fun create(business: Business) = dao.setup(business.row())

    /** Delegates the balance check and append to a single serialized transaction. */
    override suspend fun append(business: Business, entry: Entry) = dao.post(business, entry)

    /** Derives missed periods off the main thread before acquiring the publication lock. */
    override suspend fun consolidate() = withContext(Dispatchers.Default) {
        val ledger = dao.current()?.ledger() ?: return@withContext
        ledger.validate()
        val changes = ledger.pendingMonths(ledger.today(clock))
        if (changes.isNotEmpty()) dao.publish(ledger, changes)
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
