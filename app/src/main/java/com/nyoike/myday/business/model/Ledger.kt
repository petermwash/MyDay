package com.nyoike.myday.business.model

import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Currency
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/** An actionable rule violation. Messages are static and contain no private entry data. */
class LedgerIssue(message: String) : IllegalArgumentException(message)

/** Rejects an invalid command before it reaches the transaction or contributes to a total. */
internal fun ensure(valid: Boolean, message: String) {
    if (!valid) throw LedgerIssue(message)
}

/**
 * Immutable setup shared by all entries. Locking the currency and zone avoids reinterpreting
 * old minor units or silently moving an entry to another day after travel.
 * @property id Stable ledger identity used to detect unrelated or divergent backups.
 * @property currency Uppercase ISO code with a defined number of fraction digits.
 * @property zone Business time zone, independent of Day's device-local clock.
 * @property name User-facing business name, independent of the permanent identity.
 * @property stock Enables inventory purchases, opening stock and product sales at recorded cost.
 */
data class Business(val id: String, val currency: String, val zone: String, val stock: Boolean, val name: String = "My business") : Serializable {
    /** Fixed precision of this ledger. Reject unpriced units such as the ISO placeholder XXX. */
    val digits: Int = runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(-1)

    init {
        ensure(name.isNotBlank() && name.length <= 60 && name == name.trim() && name.none { it.isISOControl() },
            "Enter a business name up to 60 characters.")
        ensure(id.isNotBlank() && id.length <= 64, "Invalid business identity.")
        ensure(digits in 0..4, "Enter a valid three-letter currency code.")
        ensure(zone.length <= 80 && runCatching { ZoneId.of(zone) }.isSuccess, "Choose a valid time zone.")
    }

    /**
     * Parses a non-negative amount. A single period or comma is a decimal separator,
     * never a grouping mark. Reject excessive precision, exponents, signs and overflow
     * instead of silently rounding a payment. The caller decides whether zero is allowed.
     */
    fun money(text: String): Long {
        val value = text.trim().replace(',', '.')
        ensure(value.length <= 24 && value.matches(Regex("[0-9]+(?:[.][0-9]+)?")),
            "Enter an amount without grouping separators.")
        ensure(value.substringAfter('.', "").length <= digits,
            "$currency accepts up to $digits decimal places.")
        return try {
            BigDecimal(value).movePointRight(digits).longValueExact()
        } catch (_: ArithmeticException) {
            throw LedgerIssue("Amount exceeds the supported range.")
        }
    }

    /** Exact, ungrouped decimal representation for a prefilled amount or remaining balance. */
    fun input(minor: Long): String = BigDecimal.valueOf(minor, digits).toPlainString()

    /** Formats signed minor units with grouping, the explicit currency and no floating-point conversion. */
    fun format(minor: Long): String = "$currency " +
        String.format(Locale.US, "%,.${digits}f", BigDecimal.valueOf(minor, digits).setScale(digits, RoundingMode.UNNECESSARY))
}

/**
 * Stable event descriptions used in the editor, history and file format. Storage uses
 * [code] rather than an enum ordinal. Linked actions are offered only from their source.
 * @property code Permanent wire code for SQLite and backups.
 * @property label Short user-visible name.
 */
enum class EntryType(val code: String, val label: String) {
    /** Earned service or other income. Any unpaid part is owed to the business. */
    Income("income", "Income"),
    /** Operating cost, fee or interest incurred on the entry date. */
    Expense("expense", "Expense"),
    /** Product revenue with an explicit cost taken from available inventory. */
    Product("product", "Product sale"),
    /** Purchase for resale, held at cost until a product is sold. */
    Stock("stock", "Stock purchase"),
    /** Stock already held at setup, with no new cash movement. */
    StockStart("stock_start", "Opening stock"),
    /** Loan principal received. Interest is recorded separately as an expense. */
    Borrow("borrow", "Borrow"),
    /** Principal advanced to another party, with no operating cost. */
    Lend("lend", "Lend"),
    /** Existing customer or loan balance brought forward without new income or cash. */
    Receivable("receivable", "Already owed to me"),
    /** Existing supplier or loan balance brought forward without a new expense. */
    Payable("payable", "I already owe"),
    /** Cash contributed by the owner, independent of earned revenue. */
    Deposit("deposit", "Owner deposit"),
    /** Cash removed by the owner, independent of expenses. */
    Withdrawal("withdrawal", "Owner withdrawal"),
    /** A partial or full cash payment toward one original obligation. */
    Settlement("settlement", "Payment"),
    /** A linked reduction in revenue or costs with an explicit cash and credit split. */
    Refund("refund", "Refund"),
    /** An audit entry that cancels a mistaken event on its original date. */
    Void("void", "Void");

    /** True for events where the user can split consideration between cash and credit. */
    val split: Boolean get() = this == Income || this == Expense || this == Product || this == Stock || this == Refund

    /** Principal originates with a named counterparty, including an existing debt at setup. */
    val principal: Boolean get() = this == Borrow || this == Lend || this == Receivable || this == Payable

    /** Distinguishes a customer's or borrower's balance from a payment the business must make. */
    val incomingDebt: Boolean get() = this == Income || this == Product || this == Lend || this == Receivable

    /** Restricts stock-specific actions to businesses using the inventory cost ledger. */
    val inventory: Boolean get() = this == Stock || this == Product || this == StockStart

    /** True when an existing source is mandatory. These never appear in the new-entry picker. */
    val linked: Boolean get() = this == Settlement || this == Refund || this == Void

    /** Resolves stable persisted codes. An unknown version must never be interpreted as income. */
    companion object {
        /** Looks up [code] in the supported vocabulary or rejects an incompatible file. */
        fun decode(code: String): EntryType = entries.firstOrNull { it.code == code }
            ?: throw LedgerIssue("Unsupported entry type.")
    }
}

/**
 * A single append-only business event. All money is expressed in the profile's minor
 * units. One event can simultaneously affect cash, performance, stock and a debt.
 *
 * @property id Stable command UUID. An exact retry addresses the original event.
 * @property date Business calendar day of recognition or payment.
 * @property type Economic meaning, including linked adjustments.
 * @property amount Positive face value. A void repeats the original amount for audit.
 * @property note Description, purpose or reason for the action.
 * @property category User's classification, used for breakdowns and search.
 * @property cash Cash portion on a split entry. Null denotes the full amount. For
 * other events the direction and cash effect follow the type alone.
 * @property party Customer, supplier, lender or borrower. Required for open balances.
 * @property due Optional due date on an original debt.
 * @property cost Cost removed from stock on a product sale or restored on a return.
 * @property coversFrom Optional inclusive start of a shared expense, independent of payment day.
 * @property coversTo Inclusive last day, required whenever [coversFrom] is supplied.
 * @property source Original ID for a settlement, refund or void, null for a new transaction.
 */
data class Entry(
    val id: String, val date: LocalDate, val type: EntryType, val amount: Long,
    val note: String, val category: String = type.label, val cash: Long? = null,
    val party: String = "", val due: LocalDate? = null, val cost: Long = 0, val source: String? = null,
    val coversFrom: LocalDate? = null, val coversTo: LocalDate? = null,
) : Serializable {
    /** Amount transferred immediately for an ordinary sale or purchase. Explicit zero means full credit. */
    val immediate: Long get() = cash ?: amount

    /** The initial collectible or payable amount. Principal carries the full obligation. */
    val outstanding: Long get() = when {
        type.principal -> amount
        type.split && !type.linked -> amount - immediate
        else -> 0
    }

    /**
     * Allocates one expense without materializing daily rows. Divide by inclusive civil
     * days, assigning one extra minor unit to each earliest day until the remainder
     * is exhausted. For 100.00 across three days this gives 33.34, 33.33 and 33.33.
     * Crossing a leap day or a month boundary never changes the total charged.
     */
    fun allocation(on: LocalDate): Long {
        val first = coversFrom ?: return if (on == date && type == EntryType.Expense) amount else 0
        val last = requireNotNull(coversTo)
        if (on !in first..last) return 0
        val days = last.toEpochDay() - first.toEpochDay() + 1
        val index = on.toEpochDay() - first.toEpochDay()
        return share(amount, days, index)
    }

    /** Performs independent field checks before the replay evaluates cross-entry constraints. */
    internal fun checkFields(business: Business) {
        ensure(id.isNotBlank() && id.length <= 64 && date.year in 1..9999, "Invalid entry identity or date.")
        ensure((coversFrom == null && coversTo == null) || (type == EntryType.Expense &&
            coversFrom != null && coversTo != null && coversFrom.year >= 1 &&
            coversTo.year <= 9999 && coversTo >= coversFrom), "Check the expense coverage dates.")
        ensure(amount > 0, "Amount must be greater than zero.")
        ensure(note.isNotBlank() && note.length <= 240, "Enter a short description or reason.")
        ensure(category.isNotBlank() && category.length <= 60, "Enter a category.")
        ensure(party.length <= 100 && (outstanding == 0L || party.isNotBlank()), "Enter the person or business involved.")
        ensure(cash == null || (type.split && cash in 0..amount), "Cash must be between zero and the full amount.")
        ensure(due == null || (outstanding > 0 && due >= date && due.year <= 9999),
            "A due date needs an open balance and cannot precede the entry.")
        ensure((source != null) == type.linked && source != id, "Choose the original transaction.")
        ensure(!type.inventory || business.stock, "Stock tracking is off for this ledger.")
        ensure(cost >= 0 && (cost == 0L || type == EntryType.Product || type == EntryType.Refund),
            "Invalid stock cost.")
        ensure(type != EntryType.Product || cost > 0, "Enter the cost of the goods sold.")
    }
}

/**
 * An ordered snapshot of committed facts. Append order resolves ties on the same civil day.
 * @property business Currency, business clock and stock settings.
 * @property entries Insertion order, retained for link validation and backup reconciliation.
 * @property plans Recurring instructions in stable identity order, scoped to this ledger.
 * @property months Completed reports in calendar order, including reviewed and cleaned periods.
 */
data class Ledger(
    val business: Business, val entries: List<Entry> = emptyList(), val months: List<MonthRecord> = emptyList(),
    val plans: List<CostPlan> = emptyList(),
) {
    /** Validate references once per immutable snapshot. A copy after any posting builds its own index. */
    internal val voids: Set<String> by lazy { cancellations() }

    /** Stable civil-date order reused by daily projections and monthly reconciliation passes. */
    internal val timeline: List<Entry> by lazy { entries.sortedBy { it.date } }
}

/** Shared contract for the production Room adapter and deterministic ViewModel tests. */
interface BusinessRepository {
    /** Watches only the selected business and its entries in a consistent read. Null means setup is still needed. */
    fun observe(): Flow<Ledger?>

    /** Streams lightweight profiles for switching without reading other businesses’ transactions. */
    fun profiles(): Flow<List<Business>>

    /** Persist selection by identity. The selected profile and its rows change atomically. */
    suspend fun select(id: String)

    /** Rename without changing historical identity, currency, time zone or entries. */
    suspend fun rename(expected: Business, name: String)

    /** Save a reviewed instruction or stop it prospectively, generating due bills in the same transaction. */
    suspend fun schedule(expected: Ledger, plan: CostPlan)

    /** Submit the remaining installment legs against exactly the reviewed opening and payments. */
    suspend fun pay(expected: Ledger, installment: Installment)

    /** Initializes an empty ledger. Repeating the same setup is harmless. */
    suspend fun create(business: Business)

    /** Revalidates the entire timeline under a write lock before inserting an event exactly once. */
    suspend fun append(business: Business, entry: Entry)

    /** Rebuilds changed prior periods using the business clock, with no closure or deletion. */
    suspend fun consolidate()

    /** Changes review state only for the exact journal and period the user saw. */
    suspend fun review(expected: Ledger, period: YearMonth, close: Boolean)

    /** Removes only eligible rows after the caller has decrypted and matched the selected backup. */
    suspend fun clean(verified: Ledger, period: YearMonth, keep: Int)

    /** Restores a new ledger, an identical prefix extension or receipt-matched detail without losing newer events. */
    suspend fun restore(ledger: Ledger)
}
