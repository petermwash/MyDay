package com.nyoike.myday.business.model

import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formats a month name and unambiguous year for both the header and the exported text. */
internal val MonthReport.title: String get() = period.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))

/** Change in exact minor units. BigDecimal also covers a swing across two independently archived extremes. */
internal fun Business.change(current: Long, earlier: Long): String {
    val difference = BigDecimal.valueOf(current, digits) - BigDecimal.valueOf(earlier, digits)
    val sign = if (difference.signum() > 0) "+" else ""
    return sign + currency + " " + String.format(Locale.US, "%,.${digits}f", difference)
}

/** States the comparison window explicitly, including the shorter side of a February comparison. */
internal fun MonthView.comparison(live: Boolean): String = when {
    earlier == null -> "No comparable activity for the previous period."
    live -> "First $comparedDays days of each month · compared with ${earlier.title}"
    else -> "Compared with ${earlier.title}"
}

/**
 * Produces a portable text summary with no parties, passwords, line items or restore
 * metadata. A live export includes its cutoff, and missing periods never become losses.
 */
internal fun MonthView.readable(business: Business): String = buildString {
    val money = business::format
    val current = report
    appendLine("My Day · ${business.name} · ${current.title} · ${business.currency} · ${business.zone}")
    appendLine("Through ${current.period.atDay(current.days)} · " +
        (record?.let { (if (it.closed) "Closed" else "Provisional") + " · revision ${it.revision}" } ?: "Unreviewed"))
    appendLine("Estimated result · ${current.result.label}" +
        if (current.active == 0) "" else " · ${money(current.profit)}")
    appendLine("Income · ${money(current.income)}")
    appendLine("Costs · ${money(current.costs)}")
    current.categories.forEach { (name, value) -> appendLine("  $name · ${money(value)}") }
    if (business.stock) appendLine("  Goods sold · ${money(current.goods)}")
    appendLine("Margin · ${current.margin ?: "Unavailable"}")
    appendLine("Cash in · ${money(current.cashIn)}")
    appendLine("Cash out · ${money(current.cashOut)}")
    appendLine("Net cash movement · ${money(current.netCash)}")
    appendLine("Recorded days · ${current.active} of ${current.days}")
    appendLine("Profitable · ${current.wins}    Loss · ${current.losses}    Even · ${current.active - current.wins - current.losses}")
    current.best?.let { appendLine("Best · ${it.date} · ${money(it.profit)}") }
    current.worst?.let { appendLine("Worst · ${it.date} · ${money(it.profit)}") }
    earlier?.let {
        appendLine("Change against ${it.title} · ${comparable.days} days vs ${it.days} days")
        appendLine("Result · ${business.change(comparable.profit, it.profit)}")
        appendLine("Income · ${business.change(comparable.income, it.income)}")
        appendLine("Costs · ${business.change(comparable.costs, it.costs)}")
    }
    appendLine("Opening → closing")
    appendLine("Owed to me · ${money(current.opening.receivable)} → ${money(current.closing.receivable)}")
    appendLine("I owe · ${money(current.opening.payable)} → ${money(current.closing.payable)}")
    appendLine("Overdue to me · ${money(current.overdueIn)}")
    appendLine("Overdue to others · ${money(current.overdueOut)}")
    if (business.stock) appendLine("Stock · ${money(current.opening.stock)} → ${money(current.closing.stock)}")
    appendLine("Owner contributions · ${money(current.opening.owner)} → ${money(current.closing.owner)}")
    if (current.income > 0 && current.costs <= 0) appendLine("Check for missing operating costs.")
    record?.receipt?.let { appendLine("Cleanup on ${it.date} · ${it.count} entries removed") }
    appendLine("Estimates use recorded activity only. Unrecorded days are unknown.")
}
