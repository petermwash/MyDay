package com.nyoike.myday.business.model

import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Recurring instruction in one ledger. A zero term means paid rent. A positive term
 * means an existing loan, with principal entered once and interest billed monthly.
 * Stopping affects future instructions only. Journal facts survive cancellation.
 * @property id Stable UUID namespace for the plan and all generated commands.
 * @property label Premises or lender name. Also identifies the debt in Debts.
 * @property first First calendar month including its first day.
 * @property amount Monthly rent or initial outstanding principal in minor units.
 * @property rate Annual nominal rate in basis points, e.g. 1250 means 12.50%.
 * @property term Number of monthly loan payments, or zero for recurring rent.
 * @property payment Contractual monthly principal plus interest, in minor units.
 * @property stop Exclusive first inactive month. Null until the user stops this plan.
 */
data class CostPlan(
    val id: String, val label: String, val first: YearMonth, val amount: Long,
    val rate: Int = 0, val term: Int = 0, val payment: Long = 0, val stop: YearMonth? = null,
) : Serializable {
    /** Rent is open-ended and has no associated financing fields. */
    val loan: Boolean get() = term > 0

    /** Stable principal reference shared by all manual and assisted payments. */
    val principalId: String get() = "$id:balance"

    /** Final contractual month, including a possible larger final installment. */
    val last: YearMonth? get() = if (loan) first.plusMonths(term - 1L) else null

    init {
        ensure(id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false),
            "Invalid schedule identity.")
        ensure(label.isNotBlank() && label.length <= 80 && label == label.trim(), "Enter a name up to 80 characters.")
        ensure(first.year in 1..9999 && amount > 0 && term in 0..600 && (last?.year ?: 1) <= 9999,
            "Check the amount, start month and term (up to 600 months).")
        ensure(stop == null || stop >= first, "Invalid stop month.")
        ensure(rate in 0..100_000 && if (loan) payment > interest(amount) else rate == 0 && payment == 0L,
            "The payment must exceed the first month’s interest. Check the annual rate and term.")
        if (loan) ensure(amount <= Long.MAX_VALUE - interest(amount), "Balance and interest are too large.")
    }

    /** True during active whole months only, including the last scheduled installment. */
    fun covers(month: YearMonth): Boolean = month >= first && (stop == null || month < stop) &&
        (!loan || ChronoUnit.MONTHS.between(first, month) < term)

    /** Stable retry key. Monthly jobs may race with foreground catch-up without posting a second bill. */
    fun billId(month: YearMonth): String = "$id:$month"

    /** Monthly charge on the actual opening principal. Round once to the business currency precision. */
    fun interest(opening: Long): Long = BigDecimal.valueOf(opening).multiply(BigDecimal.valueOf(rate.toLong()))
        .divide(BigDecimal.valueOf(120_000), 0, RoundingMode.HALF_UP).longValueExact()

    /** Cap payoff at principal plus interest. A residual is due in full at the contractual end. */
    fun target(month: YearMonth, opening: Long): Long {
        val payoff = Math.addExact(opening, interest(opening))
        return if (month == last) payoff else minOf(payment, payoff)
    }

    /** Forecast assuming all payments arrive on schedule. Actual future charges use the posted principal. */
    fun forecast(): Pair<YearMonth, Long> {
        require(loan)
        var opening = amount
        var month = first
        while (true) {
            val due = target(month, opening)
            opening -= due - interest(opening)
            if (opening == 0L) return month to due
            month = month.plusMonths(1)
        }
    }
}

/**
 * Bounded editor values. Incomplete decimals and unfinished dates survive rotation.
 * @property loan True for an existing loan, false for monthly rent.
 * @property first Start month chosen before the preview.
 * @property id Stable command key, retained through retries.
 * @property label Lender or property name.
 * @property amount Principal or monthly rent in editable currency units.
 * @property rate Annual percentage, accepting at most two decimal places.
 * @property months Positive number of installments.
 * @property payment Usual monthly repayment including interest.
 */
data class CostDraft(
    val loan: Boolean, val first: YearMonth, val id: String = UUID.randomUUID().toString(),
    val label: String = "", val amount: String = "", val rate: String = "",
    val months: String = "", val payment: String = "",
) : Serializable {
    /** Normalize inputs once for both preview and commit. No floating-point currency conversion occurs. */
    fun plan(business: Business): CostPlan {
        val rentOrBalance = business.money(amount)
        if (!loan) return CostPlan(id, label.trim(), first, rentOrBalance)
        val percent = rate.trim().replace(',', '.')
        ensure(percent.matches(Regex("[0-9]{1,4}([.][0-9]{1,2})?")), "Enter an annual percentage with up to two decimal places.")
        val term = months.toIntOrNull() ?: 0
        ensure(term in 1..600, "Enter a repayment period of 1 to 600 months.")
        return CostPlan(id, label.trim(), first, rentOrBalance, BigDecimal(percent).movePointRight(2).intValueExact(),
            term, business.money(payment))
    }
}

/**
 * The monthly target is a cash budget. Only the interest is an operating cost.
 * @property plan Source instruction, scoped to the current business.
 * @property month Calendar month of this installment.
 * @property opening Principal before this month's settlements.
 * @property target Scheduled total for the whole month, independent of payment date.
 * @property interest Estimated charge already included in this month's costs.
 * @property principalDue Remaining principal portion of the target after partial payments.
 * @property interestDue Unpaid portion of this month's interest bill.
 */
data class Installment(
    val plan: CostPlan, val month: YearMonth, val opening: Long, val target: Long,
    val interest: Long, val principalDue: Long, val interestDue: Long,
) {
    /** How much remains of this target. Earlier unpaid interest remains separately visible in Debts. */
    val remaining: Long get() = principalDue + interestDue

    /** Allocate every minor unit across the calendar. Leap years and remainder cents use the rent rule. */
    fun daily(day: LocalDate): Long = if (YearMonth.from(day) != month) 0 else
        share(target, month.lengthOfMonth().toLong(), day.dayOfMonth - 1L)

    /** Build both payment legs for one atomic confirmation. Omit a zero or already settled leg. */
    fun settlements(day: LocalDate): List<Entry> {
        ensure(YearMonth.from(day) == month && remaining > 0, "Refresh the payment target.")
        return listOf(plan.billId(month) to interestDue, plan.principalId to principalDue).mapNotNull { (id, value) ->
            if (value == 0L) null else Entry(UUID.randomUUID().toString(), day, EntryType.Settlement, value,
                "Payment · ${plan.label} · " + if (id == plan.principalId) "principal" else "interest",
                party = plan.label, source = id)
        }
    }
}

/** Exact division across positive [days], assigning remaining units in ascending zero-based [index] order. */
internal fun share(amount: Long, days: Long, index: Long): Long = amount / days + if (index < amount % days) 1L else 0L

/** Read the actual outstanding principal before the first payment of [month], ignoring voided payments. */
private fun Ledger.opening(plan: CostPlan, month: YearMonth): Long = plan.amount - entries.asSequence()
    .filter { it.source == plan.principalId && it.type == EntryType.Settlement &&
        it.date < month.atDay(1) && it.id !in voids }
    .sumOf { it.amount }

/** Resolve this month's planned and unpaid amounts using all confirmed payments, including partial ones. */
fun Ledger.installments(month: YearMonth): List<Installment> = plans.filter { it.loan && it.covers(month) }.mapNotNull { plan ->
    val opening = opening(plan, month)
    if (opening <= 0L) return@mapNotNull null
    val target = plan.target(month, opening)
    val interest = plan.interest(opening)
    val principalPaid = opening - opening(plan, month.plusMonths(1))
    val paidInterest = entries.asSequence().filter { it.source == plan.billId(month) &&
        it.type == EntryType.Settlement && it.id !in voids }.sumOf { it.amount }
    Installment(plan, month, opening, target, interest, (target - interest - principalPaid).coerceAtLeast(0),
        (interest - paidInterest).coerceAtLeast(0))
}

/**
 * Builds missing charges in chronological order without generating daily rows.
 * Each rent charge is paid on the first. An interest bill stays unpaid until a real
 * settlement. No future cash, principal reduction or loan proceeds are invented.
 */
internal fun Ledger.missingBills(today: LocalDate): List<Entry> {
    if (plans.isEmpty()) return emptyList()
    val result = mutableListOf<Entry>()
    val existing = entries.associateBy { it.id }
    val current = YearMonth.from(today)
    for (plan in plans) {
        var month = plan.first
        if (!plan.covers(month) || month > current) continue
        if (plan.loan && plan.principalId !in existing) {
            result += Entry(plan.principalId, month.atDay(1), EntryType.Payable, plan.amount,
                "Loan · ${plan.label}", party = plan.label, due = requireNotNull(plan.last).atEndOfMonth())
        }
        while (month <= current && plan.covers(month)) {
            val id = plan.billId(month)
            val value = if (plan.loan) plan.interest(opening(plan, month)) else plan.amount
            if (id !in existing && value > 0) {
                val kind = if (plan.loan) "Interest" else "Rent"
                result += Entry(id, month.atDay(1), EntryType.Expense, value, "$kind · ${plan.label}", kind,
                    cash = if (plan.loan) 0L else null, party = plan.label, due = if (plan.loan) month.atEndOfMonth() else null,
                    coversFrom = month.atDay(1), coversTo = month.atEndOfMonth())
            }
            month = month.plusMonths(1)
        }
    }
    return result
}

/** Keep the stable keys of automated bills available for retries and cleanup protection. */
internal fun Ledger.managed(id: String): Boolean = plans.any { id.startsWith(it.id + ":") }

/**
 * A charge already billed for a later month must remain reproducible. An earlier
 * principal payment or reversal that changes such a bill requires a current correction.
 */
internal fun Ledger.checkSchedules() {
    ensure(plans.map { it.id }.distinct().size == plans.size, "Duplicate recurring instruction.")
    if (plans.isEmpty()) return
    val existing = entries.associateBy { it.id }
    for (plan in plans.filter { it.loan }) {
        val principal = existing[plan.principalId] ?: continue
        ensure(principal.amount == plan.amount && principal.type == EntryType.Payable, "Invalid loan balance.")
        for (bill in entries.filter { it.id.startsWith(plan.id + ":") && it.id != principal.id }) {
            val period = YearMonth.from(bill.date)
            ensure(bill.amount == plan.interest(opening(plan, period)),
                "A later interest bill already uses this balance. Record the payment in the current month.")
        }
    }
}
