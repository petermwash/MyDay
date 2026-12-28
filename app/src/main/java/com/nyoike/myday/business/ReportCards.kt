package com.nyoike.myday.business

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import java.time.LocalDate
import kotlin.math.abs

/**
 * Separates the earned result from money changing hands. Tapping a metric requests
 * its underlying daily rows. The animated bar compares the magnitudes of income
 * and costs. Only the decorative bar uses floats, never the financial calculation.
 */
@Composable
internal fun DailySummary(report: DailyReport, business: Business, actions: BusinessActions, gradient: Brush) {
    val colors = MaterialTheme.colorScheme
    val costs = Math.addExact(report.expenses, report.goods)
    val magnitude = abs(report.income.toDouble()) + abs(costs.toDouble())
    val share by animateFloatAsState(
        if (magnitude == 0.0) 0f else (abs(report.income.toDouble()) / magnitude).toFloat(),
        spring(0.85f, 130f), label = "Revenue share",
    )
    val tint by animateColorAsState(if (report.profit < 0) colors.error else colors.primary, label = "Daily result")
    Surface(color = colors.surface, shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show result calculation") {
                actions.page(BusinessPage.Daily, Breakdown.Result)
            }) {
                Text("Estimated daily result", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                Text(report.result.label, fontWeight = FontWeight.Black, color = tint,
                    style = MaterialTheme.typography.headlineSmall)
                if (report.result != ResultKind.Empty) {
                    Text(business.format(abs(report.profit)), color = colors.onSurface, fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.headlineMedium)
                }
            }
            Canvas(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp)) {
                val corners = CornerRadius(size.height / 2)
                drawRoundRect(if (magnitude > 0) colors.error.copy(alpha = 0.6f) else colors.outlineVariant,
                    cornerRadius = corners)
                if (share > 0f) drawRoundRect(gradient, size = Size(size.width * share.coerceAtMost(1f), size.height),
                    cornerRadius = corners)
            }
            MetricPair(business, Breakdown.Revenue, report.income, Breakdown.Costs, costs, actions)
            HorizontalDivider()
            MetricPair(business, Breakdown.In, report.cashIn, Breakdown.Out, report.cashOut, actions)
            Metric(business, Breakdown.Cash, report.cashChange, actions, Modifier.fillMaxWidth())
            if (business.stock) Text("Stock at cost · ${business.format(report.stock)}", color = colors.onSurfaceVariant)
            if (report.owner != 0L) Text("Net owner contributions · ${business.format(report.owner)}",
                color = colors.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(10.dp))
    DebtTotals(report, business, actions)
}

/** Balances are cumulative as of the selected day even on a day with no new activity. */
@Composable
internal fun DebtTotals(report: DailyReport, business: Business, actions: BusinessActions) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("Balances through ${report.date}", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            MetricPair(business, Breakdown.Customers, report.receivable, Breakdown.Suppliers, report.payable, actions)
        }
    }
}

/** Stacks long monetary labels or enlarged text so a total is never truncated or ellipsized. */
@Composable
private fun MetricPair(
    business: Business, left: Breakdown, first: Long, right: Breakdown, second: Long, actions: BusinessActions,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(business.format(first).length, business.format(second).length)
        if (maxWidth < (width * 19 + 16).dp * LocalDensity.current.fontScale) {
            Column {
                Metric(business, left, first, actions, Modifier.fillMaxWidth())
                Metric(business, right, second, actions, Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(business, left, first, actions, Modifier.weight(1f))
                Metric(business, right, second, actions, Modifier.weight(1f))
            }
        }
    }
}

/** Exposes the label and exact amount together as one accessible breakdown action. */
@Composable
private fun Metric(business: Business, key: Breakdown, value: Long, actions: BusinessActions, modifier: Modifier) {
    val debt = key == Breakdown.Customers || key == Breakdown.Suppliers
    Column(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Show ${key.label}") {
        actions.page(if (debt) BusinessPage.Debts else BusinessPage.Daily, key)
    }.padding(vertical = 4.dp)) {
        Text(key.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(business.format(value), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Shows one open obligation, including due status, original value and the unpaid
 * amount. A future projection can be inspected without posting a future payment.
 */
@Composable
internal fun DebtCard(
    balance: Balance, date: LocalDate, today: LocalDate, business: Business, actions: BusinessActions,
) {
    val entry = balance.entry
    val incoming = entry.type.incomingDebt
    val colors = MaterialTheme.colorScheme
    val label = if (incoming) "Collect payment" else "Make payment"
    Surface(color = colors.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entry.party, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
            Text(entry.note)
            Text("${entry.date} · ${entry.type.label} · ${business.format(entry.amount)}", color = colors.onSurfaceVariant)
            Text((if (incoming) "Owed to me" else "I owe") + " · " + business.format(balance.remaining),
                fontWeight = FontWeight.Bold)
            entry.due?.let { due ->
                val overdue = balance.overdue(date)
                Text(if (overdue) "Overdue · $due" else "Due · $due",
                    color = if (overdue) colors.error else colors.onSurfaceVariant)
            }
            Button(onClick = { actions.begin(EntryType.Settlement, entry) }, enabled = date <= today,
                modifier = Modifier.semantics { contentDescription = "$label for ${entry.party}" }) { Text(label) }
        }
    }
}

/**
 * One expandable daily or history card. Daily cards show recognized amounts and
 * actual cash separately, including a single slice of a shared expense. History
 * retains the face value, links, cancelled originals and the reason for each void.
 * @param row Immutable source for the action, even when two descriptions match.
 * @param book Ledger used to resolve parent references and exact currency formatting.
 * @param report Selected day's projection.
 * @param today Local limit for settlement and refund controls.
 * @param actions Linked operations and date navigation.
 * @param history True for all-date search, false for per-day contributions.
 */
@Composable
internal fun EventCard(
    row: Entry, book: Ledger, report: DailyReport, today: LocalDate, actions: BusinessActions, history: Boolean,
) {
    val business = book.business
    val colors = MaterialTheme.colorScheme
    val cancelled = row.id in report.voided
    val audit = row.type == EntryType.Void
    val effect = if (history) null else report.daily[row.id]
    val balance = report.balances[row.id]
    val parent = row.source?.let { id -> book.entries.find { it.id == id } }
    var expanded by rememberSaveable(row.id, report.date) { mutableStateOf(false) }
    Surface(color = colors.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button,
                onClickLabel = if (expanded) "Hide details" else "Show details") { expanded = !expanded }
                .semantics { contentDescription = "Entry ${row.note}" }.padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.note, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val stamp = if (history) "${row.date} · " else ""
                val category = if (row.category != row.type.label) " · ${row.category}" else ""
                Text("$stamp${row.type.label}$category", color = colors.onSurfaceVariant)
                if (cancelled) Text("Voided", color = colors.error, fontWeight = FontWeight.Bold)
                if (effect == null) Text(business.format(row.amount), fontWeight = FontWeight.Bold)
                else {
                    if (effect.income != 0L) Text("Income · ${business.format(effect.income)}")
                    if (effect.expense != 0L || row.coversFrom != null) Text("Cost · ${business.format(effect.expense)}")
                    if (effect.goods != 0L) Text("Goods sold · ${business.format(effect.goods)}")
                    if (effect.cash != 0L) Text("Cash · ${business.format(effect.cash)}", color = colors.primary)
                    if (effect.inventory != 0L) Text("Stock change · ${business.format(effect.inventory)}")
                    if (row.type == EntryType.Payable || row.type == EntryType.Receivable) {
                        Text("Opening balance · ${business.format(row.amount)}")
                    }
                }
                if (row.party.isNotBlank()) Text(row.party, color = colors.onSurfaceVariant)
                Text(if (expanded) "Hide details" else "Details ›", color = colors.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            AnimatedVisibility(expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider()
                    Text("Original amount · ${business.format(row.amount)}")
                    if (row.coversFrom != null) Text("Covers ${row.coversFrom} through ${row.coversTo}")
                    if (row.type.split) Text("Cash on ${row.date} · ${business.format(row.immediate)}")
                    if (parent != null) Text("Linked to ${parent.note} · ${parent.date}")
                    if (history || report.date != row.date) {
                        TextButton(onClick = {
                            actions.date(row.date)
                            actions.page(BusinessPage.Daily, Breakdown.All)
                        }) { Text("View ${row.date}") }
                    }
                    if (!history && balance != null && balance.remaining > 0) {
                        Text("Outstanding · ${business.format(balance.remaining)}")
                    }
                    if (!cancelled && !audit && (history || report.date <= today)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!history && balance != null && balance.refundable > 0 && !book.managed(row.id)) {
                                TextButton(onClick = { actions.begin(EntryType.Refund, row) }) { Text("Refund") }
                            }
                            if (!history && balance != null && balance.remaining > 0) {
                                TextButton(onClick = { actions.begin(EntryType.Settlement, row) }) { Text("Payment") }
                            }
                            val locked = book.lockedThrough?.let { minOf(row.date, row.coversFrom ?: row.date) <= it } == true
                            if (!locked && !book.managed(row.id)) TextButton(onClick = { actions.begin(EntryType.Void, row) }) {
                                Text("Void entry", color = colors.error)
                            } else if (history && row.type.split && !row.type.linked && !book.managed(row.id)) {
                                TextButton(onClick = { actions.begin(EntryType.Refund, row) }) { Text("Refund today") }
                            }
                        }
                    }
                }
            }
        }
    }
}
