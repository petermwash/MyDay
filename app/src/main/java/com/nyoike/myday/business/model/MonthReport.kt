package com.nyoike.myday.business.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/**
 * Month boundary balances in minor units. These are point-in-time values, never sums
 * of daily balances. An empty month can still have an outstanding loan or unsold stock.
 * @property receivable Amount due to the business at this boundary.
 * @property payable Principal and trade credit still owed by the business.
 * @property stock Carrying cost of unsold goods.
 * @property owner Net contributions less drawings since setup.
 */
data class Holdings(val receivable: Long, val payable: Long, val stock: Long, val owner: Long)

/**
 * One extreme among days with activity. On a tie the earliest date wins.
 * @property date Civil day in the business time zone.
 * @property profit Signed daily result in minor units.
 */
data class ResultDay(val date: LocalDate, val profit: Long)

/**
 * A full calendar month or the current month through a specified day. Raw components
 * stay in integer minor units. Derived ratios and comparisons can therefore be
 * reproduced after cleanup without storing rounded values or stale differences.
 * @property period Unique reporting month within this business.
 * @property days Number of included calendar days beginning on the first.
 * @property income Earned income after refunds.
 * @property expenses Net operating costs, including precisely allocated daily shares.
 * @property goods Cost of sales after returns, separate from operating costs.
 * @property cashIn Receipts including collections, borrowing and owner contributions.
 * @property cashOut Payments including loan principal and owner drawings.
 * @property categories Net operating costs by user category, including supplier credits.
 * @property opening Balances at the end of the previous calendar month.
 * @property closing Balances through the inclusive reporting boundary.
 * @property overdueIn Outstanding receivables whose due dates have passed.
 * @property overdueOut Outstanding payables whose due dates have passed.
 * @property active Days containing at least one effective event or cost allocation.
 * @property wins Active days with positive profit.
 * @property losses Active days with negative profit.
 * @property best Highest active result, absent when activity is unknown.
 * @property worst Lowest active result, absent when activity is unknown.
 */
data class MonthReport(
    val period: YearMonth, val days: Int,
    val income: Long, val expenses: Long, val goods: Long, val cashIn: Long, val cashOut: Long,
    val categories: Map<String, Long>, val opening: Holdings, val closing: Holdings,
    val overdueIn: Long, val overdueOut: Long, val active: Int, val wins: Int, val losses: Int,
    val best: ResultDay?, val worst: ResultDay?,
) {
    /** Combined cost for the period. Inventory purchases only enter when sold. */
    val costs: Long get() = Math.addExact(expenses, goods)

    /** Signed operating result, computed exactly before any presentation rounding. */
    val profit: Long get() = Math.subtractExact(income, costs)

    /** Cash movement for this period, including non-operating changes. */
    val netCash: Long get() = Math.subtractExact(cashIn, cashOut)

    /** No recorded activity is distinct from recorded break-even activity. */
    val result: ResultKind get() = when {
        active == 0 -> ResultKind.Empty
        profit > 0 -> ResultKind.Profit
        profit < 0 -> ResultKind.Loss
        else -> ResultKind.Even
    }

    /** One decimal percentage, undefined for missing, zero or negative net sales. */
    val margin: String? get() = if (income <= 0L) null else BigDecimal.valueOf(profit)
        .movePointRight(2).divide(BigDecimal.valueOf(income), 1, RoundingMode.HALF_UP).toPlainString() + "%"

    /** Checks the components that remain independently verifiable even after removing detail. */
    fun checkTotals() {
        ensure(period.year in 1..9999 && days in 1..period.lengthOfMonth() &&
            active in 0..days && wins in 0..active && losses in 0..(active - wins) &&
            cashIn >= 0 && cashOut >= 0 && overdueIn in 0..closing.receivable &&
            overdueOut in 0..closing.payable && opening.stock >= 0 && closing.stock >= 0 &&
            opening.receivable >= 0 && opening.payable >= 0 &&
            categories.values.fold(0L, Math::addExact) == expenses &&
            listOf(best, worst).all { if (active == 0) it == null else
                it != null && YearMonth.from(it.date) == period && it.date.dayOfMonth <= days } &&
            (best == null || best.profit >= requireNotNull(worst).profit),
            "Monthly totals do not reconcile. Keep all entries and retry.")
    }
}

/**
 * Proof of the single authorized cleanup. Contains no individual transactions.
 * @property date Business date of the successful transaction.
 * @property keep Number of prior complete months protected in addition to the current month.
 * @property count Number of fully paid, independent entries removed.
 * @property fingerprint Digest of those original entries for exact recovery from an older file.
 */
data class CleanupReceipt(val date: LocalDate, val keep: Int, val count: Int, val fingerprint: String)

/**
 * Durable review state. Review, reopening, changed provisional totals and pruning
 * each increment [revision]. A duplicate consolidation leaves it untouched.
 * @property report Completed month with reconciled balances and category totals.
 * @property revision Monotonic version for this business and calendar month.
 * @property closed True once reviewed and locked against changes.
 * @property receipt Present only while this period has summary-only history.
 */
data class MonthRecord(
    val report: MonthReport, val revision: Long, val closed: Boolean = false, val receipt: CleanupReceipt? = null,
) {
    /** The same key used by Room, the export and the monthly navigator. */
    val period: YearMonth get() = report.period
}

/**
 * Snapshot displayed by the Month tab. Comparison uses equal calendar coverage for
 * an open period and full months for a completed period. Missing data stays absent.
 * @property report Selected result through the business clock boundary.
 * @property earlier Previous comparable period, null when no fair comparison is available.
 * @property record Current persisted review, absent for a live or unsaved projection.
 * @property eligible Number of independent rows removable if all other checks pass.
 * @property comparedDays Common day count for the live comparison, including short months.
 * @property comparable Current side of the comparison when the previous month is shorter.
 * @property trend Transient active-day results for the chart. Cleaned months never expose a partial series.
 */
data class MonthView(
    val report: MonthReport, val earlier: MonthReport?, val record: MonthRecord?, val eligible: Int,
    val comparedDays: Int, val comparable: MonthReport, val trend: List<ResultDay>,
)

/** Extracts closing principal, inventory and owner values from the same replay used on Daily. */
private fun DailyReport.holdings() = Holdings(receivable, payable, stock, owner)

/**
 * Replays the two balance boundaries, then distributes each expense over only its
 * intersection with this period. Cash is always posted on the event date. Separately
 * accumulating principal changes checks that each collection affects debt exactly once.
 * This pass uses at most 31 day buckets, even for a bill spanning years.
 */
private fun Ledger.calculateMonth(period: YearMonth, days: Int): Pair<MonthReport, List<ResultDay>> {
    require(days in 1..period.lengthOfMonth())
    val first = period.atDay(1)
    val last = period.atDay(days)
    val opening = report(first.minusDays(1)).holdings()
    val end = report(last)
    var owed = opening.receivable
    var owing = opening.payable
    var stock = opening.stock
    var owner = opening.owner
    val results = sortedMapOf<LocalDate, Long>()
    val costs = sortedMapOf<String, Long>()
    var revenue = 0L
    var spending = 0L
    var goods = 0L
    var received = 0L
    var paid = 0L
    for (row in entries) {
        if (row.type == EntryType.Void || row.id in end.voided) continue
        if (row.date in first..last) {
            val effect = end.effects.getValue(row.id)
            val fixed = if (row.coversFrom == null) effect else effect.copy(expense = 0)
            results[row.date] = (results[row.date] ?: 0L) + fixed.profit
            revenue += fixed.income
            goods += fixed.goods
            spending += fixed.expense
            if (fixed.expense != 0L) costs[row.category] = (costs[row.category] ?: 0L) + fixed.expense
            received += fixed.cash.coerceAtLeast(0)
            paid -= fixed.cash.coerceAtMost(0)
            stock += fixed.inventory
            owner += fixed.owner
            val parent = row.source?.let { end.balances.getValue(it).entry } ?: row
            val delta = when (row.type) {
                EntryType.Settlement -> -row.amount
                EntryType.Refund -> row.immediate - row.amount
                else -> row.outstanding
            }
            if (parent.type.incomingDebt) owed += delta else owing += delta
        }
        val from = row.coversFrom ?: continue
        val through = minOf(requireNotNull(row.coversTo), last)
        var day = maxOf(from, first)
        while (day <= through) {
            val amount = row.allocation(day)
            results[day] = (results[day] ?: 0L) - amount
            costs[row.category] = (costs[row.category] ?: 0L) + amount
            spending += amount
            day = day.plusDays(1)
        }
    }
    val closing = end.holdings()
    ensure(closing == Holdings(owed, owing, stock, owner), "Check the month’s opening and closing balances.")
    val late = end.debts.filter { it.overdue(last) }
    val active = results.map { ResultDay(it.key, it.value) }
    return MonthReport(period, days, revenue, spending, goods, received, paid, costs, opening, closing,
        late.filter { it.entry.type.incomingDebt }.sumOf { it.remaining },
        late.filterNot { it.entry.type.incomingDebt }.sumOf { it.remaining },
        active.size, active.count { it.profit > 0 }, active.count { it.profit < 0 },
        active.maxByOrNull { it.profit }, active.minByOrNull { it.profit }).also {
        it.checkTotals()
        ensure(it.profit == results.values.sum(), "The daily results do not match this month.")
    } to active
}

/** Discards the ephemeral graph before consolidation. Only aggregates and dated extremes are persisted. */
internal fun Ledger.computeMonth(period: YearMonth, days: Int = period.lengthOfMonth()): MonthReport =
    calculateMonth(period, days).first

/** Reads a stored period by civil date, independent of device locale and time zone. */
fun Ledger.record(period: YearMonth): MonthRecord? = months.firstOrNull { it.period == period }

/** The latest reviewed month freezes all earlier postings that could change its opening balances. */
val Ledger.lockedThrough: LocalDate? get() = months.filter { it.closed }.maxOfOrNull { it.period }?.atEndOfMonth()

/** Prevents backdating a posting or its allocation into any already reviewed period. */
internal fun Ledger.checkUnlocked(row: Entry) {
    ensure(row.source == null || !managed(row.source) || row.type == EntryType.Settlement,
        "Stop future charges in Rent & loans. Generated bills can only be settled.")
    val boundary = lockedThrough ?: return
    ensure(row.date > boundary && (row.coversFrom == null || row.coversFrom > boundary),
        "This period is closed. Reopen it in Month or record a current refund.")
    if (row.type == EntryType.Void) {
        val target = entries.firstOrNull { it.id == row.source }
        ensure(target?.coversFrom?.let { it > boundary } != false, "Reopen the covered month before voiding this bill.")
    }
}

/**
 * Builds an elapsed-day comparison with an equal number of days on both sides.
 * A cleaned prior month can support only full-period comparisons. Do not substitute
 * a partial journal or treat an unrecorded period as zero sales.
 */
fun Ledger.monthView(period: YearMonth, today: LocalDate): MonthView {
    val current = YearMonth.from(today)
    require(period <= current)
    val days = if (period == current) today.dayOfMonth else period.lengthOfMonth()
    val saved = record(period)
    val (report, trend) = if (saved?.receipt != null) saved.report to emptyList()
        else calculateMonth(period, days)
    val previous = period.minusMonths(1)
    val overlap = if (period == current) minOf(days, previous.lengthOfMonth()) else days
    val priorSaved = record(previous)
    val priorDays = if (period == current) overlap else previous.lengthOfMonth()
    val earlier = when {
        previous.year < 1 -> null
        priorSaved?.receipt != null && period == current -> null
        priorDays == previous.lengthOfMonth() && priorSaved?.closed == true -> priorSaved.report
        else -> computeMonth(previous, priorDays)
    }
    val comparable = if (overlap < days && saved?.receipt == null) computeMonth(period, overlap) else report
    return MonthView(report, earlier?.takeIf { it.active > 0 && comparable.active > 0 },
        saved?.takeIf { it.report == report }, if (saved?.closed == true && saved.receipt == null)
            removable(period).size else 0, overlap, comparable, trend)
}

/**
 * Only independent cash sales and fully paid expenses wholly contained in [period]
 * qualify. Keep every linked family, credit, cross-period allocation, adjustment,
 * principal, owner and inventory movement so later replays stay exact.
 */
internal fun Ledger.removable(period: YearMonth): List<Entry> {
    val linked = entries.mapNotNullTo(hashSetOf()) { it.source }
    return entries.filter {
        YearMonth.from(it.date) == period && (it.type == EntryType.Income || it.type == EntryType.Expense) && !managed(it.id) &&
            it.outstanding == 0L && it.id !in linked && (it.coversFrom == null ||
            YearMonth.from(it.coversFrom) == period && YearMonth.from(it.coversTo) == period)
    }
}

/**
 * Verifies a proposed close or cleanup against independent Daily projections.
 * Each date is consumed immediately so a large ledger never retains 31 full replays.
 */
internal fun Ledger.verifyMonth(expected: MonthReport) {
    val period = expected.period
    ensure(computeMonth(period) == expected, "This month changed. Review the updated report.")
    var revenue = 0L
    var costs = 0L
    var goods = 0L
    var received = 0L
    var paid = 0L
    var active = 0
    for (number in 1..period.lengthOfMonth()) {
        val day = report(period.atDay(number))
        revenue += day.income
        costs += day.expenses
        goods += day.goods
        received += day.cashIn
        paid += day.cashOut
        if (day.active.isNotEmpty()) active++
    }
    ensure(revenue == expected.income && costs == expected.expenses && goods == expected.goods &&
        received == expected.cashIn && paid == expected.cashOut && active == expected.active,
        "The daily entries do not reconcile. Keep all detail and retry.")
}
