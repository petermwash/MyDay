package com.nyoike.myday.business.data

import androidx.room.Entity
import androidx.room.ForeignKey
import com.nyoike.myday.business.model.*
import java.time.LocalDate
import java.time.YearMonth

/**
 * Recurring instructions live with the ledger and survive worker restarts.
 * Civil month strings avoid reinterpretation after device time-zone changes.
 * @property book Parent business, first component of the key for efficient relations.
 * @property id Stable retry namespace unique to a single instruction.
 * @property label Premises or lender display name.
 * @property first Inclusive month in ISO format.
 * @property amount Monthly rent or starting principal in minor units.
 * @property rate Annual interest in basis points.
 * @property term Monthly installments or zero for rent.
 * @property payment Usual total loan payment in minor units.
 * @property stop Exclusive end month for a stopped instruction.
 */
@Entity(tableName = "cost_plans", primaryKeys = ["book", "id"], foreignKeys = [
    ForeignKey(entity = BusinessRow::class, parentColumns = ["id"], childColumns = ["book"]),
])
internal data class CostRow(
    val book: String, val id: String, val label: String, val first: String, val amount: Long,
    val rate: Int, val term: Int, val payment: Long, val stop: String?,
) {
    /** Restore the validated model, rejecting incompatible months or amount ranges. */
    fun plan() = CostPlan(id, label, YearMonth.parse(first), amount, rate, term, payment, stop?.let(YearMonth::parse))
}

/** Persist exactly the reviewed terms under the calling business's identity. */
internal fun CostPlan.row(book: String) = CostRow(book, id, label, first.toString(), amount, rate, term, payment, stop?.toString())

/**
 * Reject changes to previously committed terms. A new instruction begins this month
 * or next, so setup cannot silently backfill years of past bills. Stopping protects
 * posted charges. Replacing rent means stopping it first and starting the next rate.
 */
internal fun Ledger.withInstruction(plan: CostPlan, today: LocalDate): Ledger {
    val current = YearMonth.from(today)
    val prior = plans.find { it.id == plan.id }
    if (prior != null) {
        ensure(prior.stop == null && plan == prior.copy(stop = maxOf(prior.first, current.plusMonths(1))),
            "The instruction has changed. Refresh and try again.")
    } else {
        ensure(plan.stop == null && plan.first in current..current.plusMonths(1) &&
            lockedThrough?.let { plan.first.atDay(1) > it } != false, "Choose this month or next in an open period.")
        ensure(plans.none { it.loan == plan.loan && it.label.equals(plan.label, true) && it.covers(maxOf(it.first, plan.first)) },
            "A schedule with this name already exists. Choose a different name or stop it first.")
    }
    return copy(plans = (plans.filterNot { it.id == plan.id } + plan).sortedBy { it.id })
}
