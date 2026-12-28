package com.nyoike.myday.business

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import com.nyoike.myday.day.PickDate
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Uses the planner's civil-date picker for distant months and arrows for nearby
 * periods. Returning to the present restores live following. Future months are blocked.
 */
@Composable
internal fun MonthPicker(period: YearMonth, today: LocalDate, choose: (LocalDate?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val current = YearMonth.from(today)
    if (picking) PickDate(period.atDay(1), { picking = false }) {
        choose(if (it < current.atDay(1)) it.withDayOfMonth(1) else null)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { choose(period.minusMonths(1).atDay(1)) }, enabled = period > YearMonth.of(1, 1),
            modifier = Modifier.semantics { contentDescription = "Previous business month" }) {
            Text("‹", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        }
        TextButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
            AnimatedContent(period, label = "Report month") { month ->
                Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)), fontWeight = FontWeight.Bold)
            }
        }
        IconButton(onClick = { choose(if (period.plusMonths(1) == current) null else period.plusMonths(1).atDay(1)) },
            enabled = period < current, modifier = Modifier.semantics { contentDescription = "Next business month" }) {
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (period != current) TextButton(onClick = { choose(null) }) { Text("Current") }
    }
}

/**
 * Presents one immutable result from the Business ViewModel. No totals are recomputed
 * from a partial journal here. Sections scroll with the surrounding page at large fonts.
 * @param view Selected snapshot and its valid comparison, if any.
 * @param state Business clock, busy state and retry feedback.
 * @param book Source of currency and the revision checked upon explicit confirmation.
 * @param actions Controller callbacks for navigation, files and review.
 * @param gradient Shared dial colors animated by the parent theme reveal.
 */
@Composable
internal fun MonthPanel(
    view: MonthView, state: BusinessState, book: Ledger, actions: BusinessActions, gradient: Brush,
) {
    val report = view.report
    val business = book.business
    val live = report.period == YearMonth.from(state.today)
    val colors = MaterialTheme.colorScheme
    val record = view.record
    val money = business::format
    val status = when {
        live -> "Month to date · through ${report.period.atDay(report.days)}"
        report.active == 0 -> "No recorded days · ${report.title}"
        record?.receipt != null -> "Closed · summary retained"
        record?.closed == true -> "Closed · revision ${record.revision}"
        else -> "Provisional · review before closing"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ReportSection(status) {
            val tint by animateColorAsState(if (report.profit < 0L) colors.error else colors.primary,
                label = "Monthly result")
            Text(report.result.label, color = tint, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black)
            if (report.active > 0) {
                Text(money(abs(report.profit)), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black, modifier = Modifier.testTag("month-result"))
                val total = abs(report.income.toDouble()) + abs(report.costs.toDouble())
                Proportion(if (total == 0.0) 0f else (abs(report.income.toDouble()) / total).toFloat(), gradient)
                ReportValue("Income", money(report.income))
                ReportValue("Costs", money(report.costs))
                ReportValue("Profit margin", report.margin ?: "Unavailable")
                HorizontalDivider()
                Text(view.comparison(live), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                view.earlier?.let { earlier ->
                    ReportValue("Result change", business.change(view.comparable.profit, earlier.profit))
                    ReportValue("Income change", business.change(view.comparable.income, earlier.income))
                    ReportValue("Cost change", business.change(view.comparable.costs, earlier.costs))
                }
            } else Text("No activity recorded for this period. Balances may still carry forward.")
            Text("Estimate based on recorded entries.", style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
        if (state.targets.isNotEmpty()) {
            ReportSection("Repayment targets") {
                state.targets.forEach { ReportValue(it.plan.label, money(it.target)) }
                Text("Full-month payments include principal. Only interest enters costs.", color = colors.onSurfaceVariant)
            }
        }
        if (report.active > 0) {
            ReportSection("Performance") {
                ReportValue("Days with activity", "${report.active} of ${report.days}")
                Text("Profit ${report.wins} · Loss ${report.losses} · Even ${report.active - report.wins - report.losses}")
                if (view.trend.isNotEmpty()) DayBars(view, business, gradient)
                if (report.active < report.days) Text("Unrecorded days are excluded.", color = colors.onSurfaceVariant)
                report.best?.let { ReportValue("Best · ${it.date}", money(it.profit)) }
                report.worst?.let { ReportValue("Worst · ${it.date}", money(it.profit)) }
                if (record?.receipt == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            actions.date(requireNotNull(report.best).date)
                            actions.page(BusinessPage.Daily, Breakdown.All)
                        }) { Text("View best day") }
                        if (report.worst != report.best) TextButton(onClick = {
                            actions.date(requireNotNull(report.worst).date)
                            actions.page(BusinessPage.Daily, Breakdown.All)
                        }) { Text("View worst day") }
                    }
                }
            }
            ReportSection("Cost breakdown") {
                if (report.income > 0 && report.costs <= 0) {
                    Text("No net costs recorded. Check for missing rent, fees or supplies.", color = colors.error)
                }
                if (report.categories.isEmpty()) Text("No operating costs recorded.", color = colors.onSurfaceVariant)
                val largest = report.categories.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1) ?: 1L
                report.categories.entries.sortedByDescending { it.value }.forEach { (category, value) ->
                    ReportValue(category, money(value))
                    Proportion(abs(value).toFloat() / largest, gradient)
                }
                if (business.stock) ReportValue("Goods sold", money(report.goods))
            }
        }
        ReportSection("Cash movement") {
            ReportValue("Cash in", money(report.cashIn))
            ReportValue("Cash out", money(report.cashOut))
            ReportValue("Net movement", money(report.netCash))
        }
        ReportSection("Opening → closing") {
            ReportValue("Owed to me", "${money(report.opening.receivable)} → ${money(report.closing.receivable)}")
            ReportValue("I owe", "${money(report.opening.payable)} → ${money(report.closing.payable)}")
            if (report.overdueIn > 0) Text("Overdue to me · ${money(report.overdueIn)}", color = colors.error)
            if (report.overdueOut > 0) Text("Overdue to others · ${money(report.overdueOut)}", color = colors.error)
            if (business.stock) ReportValue("Stock at cost", "${money(report.opening.stock)} → ${money(report.closing.stock)}")
            if (report.opening.owner != 0L || report.closing.owner != 0L)
                ReportValue("Net owner contributions", "${money(report.opening.owner)} → ${money(report.closing.owner)}")
            TextButton(onClick = {
                actions.date(report.period.atDay(report.days))
                actions.page(BusinessPage.Debts, Breakdown.All)
            }) { Text("View closing debts") }
        }
        ReportSection("Report and review") {
            Text("Save a readable text report without customer names. This file is unencrypted and cannot restore entries.")
            OutlinedButton(onClick = { actions.export(view) }, enabled = !state.busy) { Text("Save text report") }
            if (state.monthFailed || !live && report.active > 0 && record == null) {
                Text("The saved report needs a refresh. Your entries are available.", color = colors.onSurfaceVariant)
                TextButton(onClick = actions.refresh) { Text("Refresh reports") }
            }
            if (live) Text("Review and close after the month ends. All entries are kept by default.")
            else if (record != null) ReviewMonth(view, record, state, book, actions)
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Rounded theme surface with one heading and flexible, vertically spaced content. */
@Composable
internal fun ReportSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** Allows the amount to move to its own line at high text scales or for long currency values. */
@Composable
internal fun ReportValue(label: String, amount: String) {
    FlowRow(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.padding(end = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(amount, fontWeight = FontWeight.Bold)
    }
}

/** Decorative spring fill. Exact accessible amounts always appear beside the bar. */
@Composable
private fun Proportion(fraction: Float, gradient: Brush) {
    val animated by animateFloatAsState(fraction, spring(0.85f, 130f), label = "Monthly proportion")
    val track = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val ends = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = ends)
        drawRoundRect(gradient, size = Size(size.width * animated.coerceIn(0f, 1f), size.height), cornerRadius = ends)
    }
}

/**
 * Opening a report never confirms it. A changed ledger invalidates the dialog,
 * and only the latest closed period may reopen. A receipt replaces destructive
 * controls until detail is recovered from the original encrypted backup.
 */
@Composable
private fun ReviewMonth(view: MonthView, record: MonthRecord, state: BusinessState, book: Ledger, actions: BusinessActions) {
    var confirming by remember(book, record) { mutableStateOf(false) }
    val receipt = record.receipt
    if (receipt != null) {
        Text("Cleanup receipt · ${receipt.date}", fontWeight = FontWeight.Bold)
        Text("${receipt.count} entries removed. Kept the current month and ${receipt.keep} prior months. " +
            "Restore the original encrypted backup to recover detail.")
        TextButton(onClick = { actions.document(true) }) { Text("Restore detail") }
        return
    }
    val close = !record.closed
    val label = if (close) "Review and close" else "Reopen month"
    if (close && record.report.active > 0 || !close && book.lockedThrough == record.period.atEndOfMonth()) {
        Button(onClick = { confirming = true }, enabled = !state.busy) { Text(label) }
    } else if (!close) Text("Reopen later closed months first to change this period.")
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("${record.report.title} · $label") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (close) "Confirm you reviewed costs, debts and the result. This locks postings and expense " +
                    "coverage through ${record.period.atEndOfMonth()}. Future payments and refunds stay available. " +
                    "Closing keeps all entries." else "Allow corrections after the last remaining closed period. " +
                    "The report becomes provisional and will update with new entries.")
            }
        },
        confirmButton = {
            Button(onClick = {
                confirming = false
                actions.review(book, record.period, close)
            }) { Text(if (close) "Close month" else "Confirm reopening") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } })
    AnimatedVisibility(record.closed) {
        Retention(view, record, state, actions)
    }
}

/**
 * One-shot retention choice. Every fresh visit starts at Keep all. No preference
 * or worker can authorize deletion. The separate picker and confirmation sheet
 * require a matching encrypted export after the review.
 */
@Composable
private fun Retention(view: MonthView, record: MonthRecord, state: BusinessState, actions: BusinessActions) {
    var keep by remember(record, state.today) { mutableIntStateOf(-1) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text("Optional cleanup", fontWeight = FontWeight.Bold)
        Text("Keep all detail, or protect the current month plus a number of complete months. Only ${record.report.title} is selected.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-1, 0, 3, 6, 12).forEach { months ->
                FilterChip(selected = keep == months, onClick = { keep = months }, label = {
                    Text(when (months) {
                        -1 -> "Keep all"
                        0 -> "Current only"
                        else -> "+$months months"
                    })
                })
            }
        }
        when {
            keep < 0 -> Text("All transactions will be retained.")
            record.period >= YearMonth.from(state.today).minusMonths(keep.toLong()) ->
                Text("This month is protected by your selection.")
            view.eligible == 0 -> Text("No independent cash entries are eligible. All linked records are protected.")
            else -> {
                Text("${view.eligible} fully paid income or expense entries can be removed. Daily totals, receipts and " +
                    "exact recalculation will be unavailable until restored. Debts, linked records, stock and shared " +
                    "costs spanning months are kept.")
                Text("First export a new encrypted backup. Then choose that file to verify it.")
                OutlinedButton(onClick = { actions.document(false) }, enabled = !state.busy) { Text("Export encrypted backup") }
                Button(onClick = {
                    actions.cleanup(CleanupRequest(record.period, record.revision, keep, view.eligible))
                }, enabled = !state.busy) { Text("Choose backup for cleanup") }
            }
        }
    }
}

/**
 * Grows signed day bars out of the zero line using the planner's damped spring.
 * Each civil day owns one slot. Blank slots have no record, a dot is break-even,
 * and direction distinguishes loss from profit without relying on hue. The speech
 * description supplies exact values independently of the decorative pixel scale.
 */
@Composable
private fun DayBars(view: MonthView, business: Business, gradient: Brush) {
    val colors = MaterialTheme.colorScheme
    val scale = remember(view.trend) { view.trend.maxOf { abs(it.profit) }.coerceAtLeast(1L).toFloat() }
    val speech = remember(view.trend, business) {
        view.trend.joinToString(separator = ". ", prefix = "Daily results. ") {
            "${it.date} · ${business.format(it.profit)}"
        }
    }
    val progress = remember(view.trend) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, spring(0.85f, 130f)) }
    Canvas(Modifier.fillMaxWidth().height(108.dp).semantics { contentDescription = speech }) {
        val mid = size.height / 2
        val slot = size.width / view.report.days
        val width = slot * 0.67f
        val corners = CornerRadius(minOf(width / 2, 3.dp.toPx()))
        drawLine(colors.outlineVariant, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
        for (point in view.trend) {
            val center = slot * (point.date.dayOfMonth - 0.5f)
            val length = maxOf(2.dp.toPx(), mid * abs(point.profit).toFloat() / scale) * progress.value.coerceIn(0f, 1f)
            val left = center - width / 2
            when {
                point.profit > 0 -> drawRoundRect(gradient, Offset(left, mid - length), Size(width, length), corners)
                point.profit < 0 -> drawRoundRect(colors.error, Offset(left, mid), Size(width, length), corners)
                else -> drawCircle(colors.onSurfaceVariant, minOf(2.dp.toPx(), width / 2), Offset(center, mid))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Day 1", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Text("Day ${view.report.days}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    }
}
