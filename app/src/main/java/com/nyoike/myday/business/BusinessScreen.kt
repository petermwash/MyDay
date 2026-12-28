package com.nyoike.myday.business

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import com.nyoike.myday.day.PickDate
import com.nyoike.myday.day.ThemeToggle
import com.nyoike.myday.day.blockWhen
import com.nyoike.myday.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.hypot

/** A value-free shortcut keeps customer names, debt and profit out of the personal planner. */
@Composable
internal fun BusinessShortcut(open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = open, shape = CircleShape, color = colors.surface, modifier = Modifier.heightIn(min = 48.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(18.dp)) {
                listOf(0.45f, 0.75f, 1f).forEachIndexed { index, ratio ->
                    val x = size.width * (0.14f + index * 0.36f)
                    drawLine(colors.primary, Offset(x, size.height * 0.9f), Offset(x, size.height * (1f - ratio * 0.9f)),
                        3.dp.toPx(), StrokeCap.Round)
                }
            }
            Text("Business", color = colors.primary, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * A business-only destination using the original clock palette, theme reveal and
 * spring transitions. The independently pinned calendar stays above each tab. The
 * journal can scroll without moving the primary add action out of reach.
 * @param state Current immutable date, posting and balance projection.
 * @param dark Resolved shared appearance.
 * @param actions Navigation, setup and posting requests owned by the controller.
 * @param setDark Persists the theme through Day's existing appearance store.
 */
@Composable
internal fun BusinessScreen(state: BusinessState, dark: Boolean, actions: BusinessActions, setDark: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var origin by remember { mutableStateOf(Offset.Zero) }
    val daylight by animateFloatAsState(if (dark) 0f else 1f, tween(800), label = "Business daylight")
    var menu by remember { mutableStateOf(false) }
    val book = state.ledger
    val gradient = Brush.linearGradient(clockPalette(daylight).dial.take(2))
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(Paper, hypot(size.width, size.height) * daylight, origin) }
        Column(Modifier.safeDrawingPadding().widthIn(max = 680.dp).fillMaxSize().padding(vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.adding) TextButton(onClick = { actions.adding(false) }, enabled = !state.busy) { Text("Cancel") }
                else TextButton(onClick = actions.exit, enabled = !state.busy) { Text("‹ Day") }
                Spacer(Modifier.weight(1f))
                if (book != null && !state.adding) {
                    Box {
                        TextButton(onClick = { menu = true }) { Text("Backup") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Export encrypted backup") }, onClick = {
                                menu = false
                                actions.document(false)
                            })
                            DropdownMenuItem(text = { Text("Restore backup") }, onClick = {
                                menu = false
                                actions.document(true)
                            })
                        }
                    }
                }
                ThemeToggle(dark, Modifier.size(48.dp).clip(CircleShape).background(colors.surface).onGloballyPositioned {
                    origin = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                }) { setDark(!dark) }
            }
            when {
                state.failed -> Column(Modifier.padding(20.dp)) {
                    Text("Couldn’t read the ledger. Your records have not been replaced.", color = colors.error)
                    Button(onClick = actions.retry) { Text("Retry") }
                }
                state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                book == null || state.adding -> Box(Modifier.weight(1f)) { SetupBusiness(state, actions) }
                else -> {
                    Column(Modifier.weight(1f)) {
                        key(book.business.id) { BusinessPages(state, book, actions, gradient) }
                    }
                    if (state.page == BusinessPage.Daily || state.page == BusinessPage.Debts) {
                        Button(onClick = {
                            if (state.locked) actions.page(BusinessPage.Month, Breakdown.All)
                            else actions.begin(EntryType.Income, null)
                        },
                            enabled = !state.busy && state.date <= state.today && state.report != null,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                                .heightIn(min = 52.dp)) {
                            Text(when {
                                state.date > state.today -> "Future date · Read only"
                                state.locked -> "Closed period · View month"
                                else -> "+ Entry"
                            },
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            state.message?.let { message ->
                Surface(shape = RoundedCornerShape(20.dp), color = colors.surface, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        TextButton(onClick = actions.dismiss) { Text("Dismiss") }
                    }
                }
            }
        }
    }
}

/**
 * Shared date and page controls live inside the scrollable area to keep them accessible
 * in landscape and at large font scales. Only visible cards are composed. Changing a
 * page moves the outgoing list aside and immediately blocks its input.
 */
@Composable
private fun BusinessPages(state: BusinessState, book: Ledger, actions: BusinessActions, gradient: Brush) {
    val colors = MaterialTheme.colorScheme
    val report = state.report
    val matches = remember(state.query, book, state.page) {
        if (state.page == BusinessPage.History) state.history() else emptyList()
    }
    AnimatedContent(targetState = state.page, transitionSpec = {
        val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
        (slideInHorizontally { direction * it / 4 } + fadeIn()) togetherWith
            (slideOutHorizontally { -direction * it / 4 } + fadeOut())
    }, label = "Ledger tabs") { page ->
        LazyColumn(Modifier.fillMaxSize().testTag("business-scroll").blockWhen(page != state.page),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                BusinessPicker(state, book.business, actions, gradient)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BusinessPage.entries.forEach { tab ->
                        FilterChip(page == tab, onClick = { actions.page(tab, Breakdown.All) }, label = { Text(tab.label) })
                    }
                }
                if (page == BusinessPage.Month) MonthPicker(state.period, state.today, actions.date)
                else if (page != BusinessPage.History && page != BusinessPage.Costs) BusinessDate(state.date, state.today, actions.date)
            }
            if (report == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } else when (page) {
                BusinessPage.Costs -> {
                    item { CostHeader(book, state, actions) }
                    items(book.plans.sortedByDescending { it.first }, key = { it.id }) { plan ->
                        PlanCard(plan, book.business, state, actions)
                    }
                }
                BusinessPage.Month -> item {
                    val month = state.month
                    if (month == null || month.report.period != state.period) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else MonthPanel(month, state, book, actions, gradient)
                }
                BusinessPage.Daily -> if (book.record(YearMonth.from(report.date))?.receipt != null) {
                    item {
                        Text("Daily detail was cleaned up. The full monthly result is still available.",
                            color = colors.onBackground)
                        TextButton(onClick = { actions.page(BusinessPage.Month, Breakdown.All) }) { Text("View month") }
                    }
                } else {
                    item { DailySummary(report, book.business, actions, gradient) }
                    if (state.targets.isNotEmpty()) item { BudgetCard(state, book.business, actions) }
                    item { BreakdownHeader(state.filter, page, actions) }
                    val rows = report.active.asReversed().filter { state.filter.includes(report.daily.getValue(it.id)) }
                    if (rows.isEmpty()) item {
                        Text(if (report.active.isEmpty()) "No activity recorded for this date." else "No matching entries.",
                            color = colors.onSurfaceVariant)
                    }
                    items(rows, key = { it.id }) { row ->
                        EventCard(row, book, report, state.today, actions, history = false)
                    }
                }
                BusinessPage.Debts -> {
                    item { DebtTotals(report, book.business, actions) }
                    item { BreakdownHeader(state.filter, page, actions) }
                    val debts = state.debts()
                    if (debts.isEmpty()) item { Text("No outstanding balances.", color = colors.onSurfaceVariant) }
                    items(debts, key = { it.entry.id }) { balance ->
                        DebtCard(balance, report.date, state.today, book.business, actions)
                    }
                }
                BusinessPage.History -> {
                    if (book.months.any { it.receipt != null }) item {
                        Text("History includes retained entries only. See Month for cleaned periods.",
                            color = colors.onSurfaceVariant)
                    }
                    item {
                        OutlinedTextField(state.query, actions.search, singleLine = true,
                            label = { Text("Search all dates") }, modifier = Modifier.fillMaxWidth().testTag("journal-search"),
                            textStyle = LocalTextStyle.current.copy(color = colors.onBackground))
                    }
                    if (matches.isEmpty()) item { Text("No matching entries.", color = colors.onSurfaceVariant) }
                    items(matches, key = { it.id }) { row ->
                        EventCard(row, book, report, state.today, actions, history = true)
                    }
                }
            }
        }
    }
}

/** Provides adjacent-day controls, direct month or year selection and a return to business today. */
@Composable
private fun BusinessDate(date: LocalDate, today: LocalDate, choose: (LocalDate?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) PickDate(date, { picking = false }, choose)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { choose(date.minusDays(1)) }, enabled = date > LocalDate.of(1, 1, 1),
            modifier = Modifier.semantics { contentDescription = "Previous business day" }) {
            Text("‹", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineSmall)
        }
        TextButton(onClick = { picking = true }, modifier = Modifier.weight(1f).testTag("business-date")) {
            Text(date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy")), fontWeight = FontWeight.Bold)
        }
        IconButton(onClick = { choose(date.plusDays(1)) }, enabled = date < LocalDate.of(9999, 12, 31),
            modifier = Modifier.semantics { contentDescription = "Next business day" }) {
            Text("›", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineSmall)
        }
        if (date != today) TextButton(onClick = { choose(null) }) { Text("Today") }
    }
}

/** Names the selected breakdown and offers a way back to the complete daily or debt list. */
@Composable
private fun BreakdownHeader(filter: Breakdown, page: BusinessPage, actions: BusinessActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val heading = if (page == BusinessPage.Debts && filter == Breakdown.All) "Open balances" else filter.label
        Text(heading, Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (filter != Breakdown.All) TextButton(onClick = { actions.page(page, Breakdown.All) }) { Text("Show all") }
    }
}
