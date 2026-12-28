package com.nyoike.myday.business.model

import com.nyoike.myday.business.model.EntryType.*
import java.time.LocalDate

/**
 * Signed contributions from one active event. Positive costs reduce profit. Positive
 * cash enters the business. The cost of stock is matched once, when sold.
 * @property income Earned revenue after customer refunds.
 * @property expense Operating costs after supplier credits.
 * @property goods Cost of products sold net of any returned stock.
 * @property cash Signed cash received or paid, including principal and owner activity.
 * @property inventory Change in the carrying value of unsold stock.
 * @property owner Change in net owner contributions, independent of performance.
 */
data class Effect(
    val income: Long = 0, val expense: Long = 0, val goods: Long = 0,
    val cash: Long = 0, val inventory: Long = 0, val owner: Long = 0,
) {
    /** Earned result in minor units, with overflow rejected instead of wrapping the sign. */
    val profit: Long get() = Math.subtractExact(Math.subtractExact(income, expense), goods)
}

/**
 * Original event plus all active linked effects through the date under consideration.
 * @property entry Sale, expense, principal or other original event.
 * @property remaining Unsettled balance, always non-negative on a valid timeline.
 * @property refunded Total face value already refunded, including credits against debt.
 * @property returned Cost put back into inventory by customer returns.
 */
data class Balance(
    val entry: Entry, val remaining: Long = entry.outstanding, val refunded: Long = 0, val returned: Long = 0,
) {
    /** At most the unrefunded price of a sale or purchase can be reversed. */
    val refundable: Long get() = if (entry.type.split) entry.amount - refunded else 0

    /** True when this open balance is overdue at the close of [date]. */
    fun overdue(date: LocalDate): Boolean = remaining > 0 && entry.due?.isBefore(date) == true

    /**
     * Applies one receipt or payment to principal only. Collecting 2,000 against a 5,000
     * sale with 3,000 already received leaves zero outstanding and adds no new income.
     * A competing settlement must be rejected if the first writer consumed the balance.
     */
    internal fun settle(amount: Long): Balance {
        ensure(amount <= remaining, "Payment exceeds the outstanding balance.")
        return copy(remaining = remaining - amount)
    }

    /**
     * A refund splits into actual cash and cancellation of an unpaid portion. Neither
     * side may exceed what remains. Returned goods can restore at most their original
     * cost. Vendor refunds for stock remove the refunded cost from inventory.
     */
    internal fun refund(row: Entry): Balance {
        ensure(row.amount <= refundable, "Refund exceeds the unrefunded amount.")
        val credit = row.amount - row.immediate
        ensure(credit <= remaining, "The credit exceeds the unpaid balance. Increase the cash refund.")
        ensure(row.immediate <= refundable - remaining, "Cash refund exceeds the amount paid.")
        ensure(row.cost <= entry.cost - returned, "Returned stock exceeds the original cost.")
        return copy(remaining = remaining - credit, refunded = refunded + row.amount, returned = returned + row.cost)
    }
}

/**
 * A day with only a loan has recorded activity and a zero operating result.
 * @property label Explicit explanation displayed above the magnitude of the daily result.
 */
enum class ResultKind(val label: String) {
    /** No active entries for this business date. */
    Empty("No entries"),
    /** Net earnings exceed the recorded costs. */
    Profit("Profit"),
    /** Recorded costs exceed net earnings. */
    Loss("Loss"),
    /** Active entries have a zero net result, including principal-only days. */
    Even("Break-even"),
}

/**
 * One daily projection plus balances carried from prior dates. History includes audit
 * records, while totals and breakdowns use only effective rows on [date].
 * @property date Independent business date, inclusive through the end of that day.
 * @property active Current day's non-void events, in posting order.
 * @property effects Full face-value components through the selected day for backup reconciliation.
 * @property daily Selected-day components, including any time-apportioned expenses.
 * @property balances All original event balances through this date, even when paid.
 * @property voided Identities cancelled by audit entries.
 * @property stock Unsold inventory at cost, including prior dates.
 * @property owner Net cash introduced by the owner through this date.
 */
data class DailyReport(
    val date: LocalDate, val active: List<Entry>, val effects: Map<String, Effect>,
    val balances: Map<String, Balance>, val voided: Set<String>, val stock: Long, val owner: Long,
    val daily: Map<String, Effect>,
) {
    /** One effect for every active event, including those that only change principal. */
    private val lines = daily.values

    /** Recognized income less linked sales refunds for this business date. */
    val income = lines.total { it.income }

    /** Expenses incurred less expense credits, excluding unsold stock. */
    val expenses = lines.total { it.expense }

    /** Matched cost of the goods sold, net of stock returned by customers. */
    val goods = lines.total { it.goods }

    /** Estimated net profit or loss. Borrowings, repayments and owner movements have no effect. */
    val profit = Math.subtractExact(Math.subtractExact(income, expenses), goods)

    /** Receipts including principal recovered and money borrowed. */
    val cashIn = lines.total { it.cash.coerceAtLeast(0) }

    /** Positive magnitude of payments, including purchases for stock and owner drawings. */
    val cashOut = lines.total { -it.cash.coerceAtMost(0) }

    /** Net movement for this day only. It is independent of outstanding balances. */
    val cashChange = cashIn - cashOut

    /** Open balances sorted by due date, leaving undated items last. */
    val debts = balances.values.filter { it.remaining > 0 }.sortedBy { it.entry.due ?: LocalDate.MAX }

    /** All amounts still owed by customers and borrowers at the close of this date. */
    val receivable = debts.filter { it.entry.type.incomingDebt }.total { it.remaining }

    /** Open supplier costs and outstanding loan principal owed by the business. */
    val payable = debts.filterNot { it.entry.type.incomingDebt }.total { it.remaining }

    /** Makes the distinction between an empty day and a recorded zero result explicit. */
    val result = when {
        active.isEmpty() -> ResultKind.Empty
        profit > 0 -> ResultKind.Profit
        profit < 0 -> ResultKind.Loss
        else -> ResultKind.Even
    }
}

/** Sums exactly. A rejected oversized ledger must never show a loss as profit, or vice versa. */
private inline fun <T> Iterable<T>.total(value: (T) -> Long) =
    fold(0L) { sum, row -> Math.addExact(sum, value(row)) }

/** Maps an original event to its signed contributions, leaving credit tracking to [Balance]. */
private fun Entry.originalEffect(): Effect = when (type) {
    Income, Product -> Effect(income = amount, goods = cost, cash = immediate, inventory = -cost)
    Expense -> Effect(expense = amount, cash = -immediate)
    Stock -> Effect(inventory = amount, cash = -immediate)
    StockStart -> Effect(inventory = amount)
    Borrow -> Effect(cash = amount)
    Lend -> Effect(cash = -amount)
    Receivable, Payable -> Effect()
    Deposit -> Effect(cash = amount, owner = amount)
    Withdrawal -> Effect(cash = -amount, owner = -amount)
    else -> throw LedgerIssue("This entry needs an original transaction.")
}

/** Reverses the relevant components on the refund date. An unpaid credit moves no cash. */
private fun Entry.refundEffect(original: Entry): Effect = when (original.type) {
    Income, Product -> Effect(income = -amount, cash = -immediate, goods = -cost, inventory = cost)
    Expense -> Effect(expense = -amount, cash = immediate)
    Stock -> Effect(inventory = -amount, cash = immediate)
    else -> throw LedgerIssue("Only sales and purchases can be refunded.")
}

/**
 * Checks durable identities and backward links in insertion order before evaluating
 * civil dates. Corrections cancel exactly one event on its original date. Reversing
 * a settlement reopens the obligation, unless later rows would become inconsistent.
 */
private fun Ledger.cancellations(): Set<String> {
    val seen = mutableMapOf<String, Entry>()
    val removed = mutableSetOf<String>()
    for (row in entries) {
        row.checkFields(business)
        ensure(seen.put(row.id, row) == null, "Duplicate entry identity.")
        val target = row.source ?: continue
        val parent = seen[target] ?: throw LedgerIssue("The original entry is missing.")
        ensure(parent.date <= row.date && target !in removed, "Check the original entry and its date.")
        if (row.type == Void) {
            ensure(parent.type != Void && parent.date == row.date && parent.amount == row.amount,
                "A correction must cancel one original event on its date.")
            removed += target
        } else {
            ensure(!parent.type.linked, "Select the original sale, cost or debt.")
        }
    }
    return removed
}

/**
 * Replays the sparse journal in civil-date order with insertion order as the tie-breaker.
 * Jobs on earlier dates must still be valid for all later payments and stock movements.
 * [date] is the inclusive closing boundary. The projection never writes a cached total.
 * Only active, linked entries move balances, so a partial settlement never earns a sale twice.
 *
 * @throws LedgerIssue if a reference, payment, credit or inventory movement is inconsistent.
 * @throws ArithmeticException if a total exceeds the supported minor-unit range.
 */
fun Ledger.report(date: LocalDate): DailyReport {
    val removed = cancellations()
    val balances = linkedMapOf<String, Balance>()
    val effects = mutableMapOf<String, Effect>()
    val ordered = entries.sortedBy { it.date }
    var stock = 0L
    var owner = 0L
    for (row in ordered) {
        if (row.date > date) break
        if (row.type == Void || row.id in removed) continue
        val effect = if (row.source == null) {
            balances[row.id] = Balance(row)
            row.originalEffect()
        } else {
            val original = balances[row.source] ?: throw LedgerIssue("Void linked payments and refunds first.")
            when (row.type) {
                Settlement -> {
                    balances[row.source] = original.settle(row.amount)
                    Effect(cash = if (original.entry.type.incomingDebt) row.amount else -row.amount)
                }
                Refund -> {
                    balances[row.source] = original.refund(row)
                    row.refundEffect(original.entry)
                }
                else -> throw LedgerIssue("Invalid link.")
            }
        }
        stock = Math.addExact(stock, effect.inventory)
        ensure(stock >= 0, "Insufficient stock at cost. Record the purchase or opening stock first.")
        owner = Math.addExact(owner, effect.owner)
        effects[row.id] = effect
    }
    // A bill can be paid before, during or after its coverage period. Only the
    // recognition slice moves across days. Cash and the liability stay on the bill date.
    val active = ordered.filter { row ->
        row.type != Void && row.id !in removed && (row.date == date ||
            (row.coversFrom != null && date in row.coversFrom..requireNotNull(row.coversTo)))
    }
    val daily = active.associate { row ->
        val actual = if (row.date == date) effects.getValue(row.id) else Effect()
        row.id to if (row.coversFrom == null) actual else actual.copy(expense = row.allocation(date))
    }
    return DailyReport(date, active, effects, balances, removed, stock, owner, daily)
}

/**
 * Validates the complete timeline before committing or restoring, including activity
 * after a backdated change. Bounding the sum of absolute postings also protects every
 * daily subset and intermediate balance from overflow without rounding money.
 */
fun Ledger.validate() {
    try {
        entries.total { Math.addExact(it.amount, it.cost) }
        ensure(months.zipWithNext().all { (a, b) -> a.period < b.period }, "Duplicate or unordered months.")
        for (record in months) {
            val report = record.report
            report.checkTotals()
            ensure(record.revision > 0 && report.days == record.period.lengthOfMonth(), "Invalid monthly revision.")
            record.receipt?.let {
                ensure(record.closed && it.count > 0 && it.keep in listOf(0, 3, 6, 12) &&
                    it.date > record.period.atEndOfMonth() && it.fingerprint.length == 64,
                    "Invalid cleanup receipt.")
            }
        }
        report(entries.maxOfOrNull { it.date } ?: LocalDate.MIN)
    } catch (_: ArithmeticException) {
        throw LedgerIssue("The ledger exceeds the supported money range.")
    }
}
