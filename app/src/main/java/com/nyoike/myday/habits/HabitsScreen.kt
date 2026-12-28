package com.nyoike.myday.habits

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nyoike.myday.day.PickDate
import com.nyoike.myday.day.ThemeToggle
import com.nyoike.myday.day.WeekDock
import com.nyoike.myday.day.blockWhen
import com.nyoike.myday.habits.model.*
import com.nyoike.myday.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.hypot

/**
 * The Habits destination shares Day's week dock, date picker and circular theme reveal.
 * A history drill-down retains its own scroll state during exit and becomes inert as
 * soon as navigation changes. Back first returns to the list, then the previous Day panel.
 *
 * @param state Current repository snapshot, navigation and pending IDs.
 * @param selected Civil date shared with the clock and planner.
 * @param dark Resolved appearance. Motion interpolates the original clock stops.
 * @param actions Commands shared with both agenda surfaces.
 * @param choose Pins a date even across month and year boundaries.
 * @param today Restores live following in the shared Day controller.
 * @param setDark Persists a manual theme choice using the existing appearance store.
 */
@Composable
internal fun HabitsScreen(
    state: HabitsState, selected: LocalDate, dark: Boolean, actions: HabitActions,
    choose: (LocalDate) -> Unit, today: () -> Unit, setDark: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reveal by animateFloatAsState(if (dark) 0f else 1f, tween(800), label = "Habit daylight")
    var origin by remember { mutableStateOf(Offset.Zero) }
    val back = { actions.navigate(state.detail != null, null) }
    BackHandler(state.open && state.editor == null) { back() }
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(Paper, hypot(size.width, size.height) * reveal, origin) }
        Column(Modifier.safeDrawingPadding().widthIn(max = 620.dp).fillMaxSize().padding(top = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back) { Text(if (state.detail == null) "‹ Day" else "‹ Habits") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = today) { Text("Today") }
                ThemeToggle(dark, Modifier.size(48.dp).clip(CircleShape).background(colors.surface)
                    .onGloballyPositioned {
                        origin = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                    }) { setDark(!dark) }
            }
            when {
                state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.failed -> Column(Modifier.padding(20.dp)) {
                    Text("Couldn’t load habits from this device.", color = colors.error)
                    Button(onClick = actions.retry) { Text("Retry") }
                }
                else -> AnimatedContent(targetState = state.detail, modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val sign = if (targetState == null) -1 else 1
                        (slideInHorizontally { sign * it / 3 } + fadeIn()) togetherWith
                            (slideOutHorizontally { -sign * it / 3 } + fadeOut())
                    }, label = "Habit history") { id ->
                    val habit = state.habits.find { it.id == id }
                    Column(Modifier.fillMaxSize().blockWhen(state.detail != id).verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (habit == null) {
                            HabitList(state, selected, dark, actions, choose, reveal)
                        } else {
                            HabitHistory(state, habit, selected, dark, actions, choose)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shows due goals first. Rest days and upcoming schedules stay discoverable, while
 * archived entries are collapsed until requested. The selected week also navigates Day.
 */
@Composable
private fun HabitList(
    state: HabitsState, selected: LocalDate, dark: Boolean, actions: HabitActions,
    choose: (LocalDate) -> Unit, daylight: Float,
) {
    val colors = MaterialTheme.colorScheme
    val cards = state.habits.map { it.onDate(selected, state.today) }
    val due = cards.filter { it.due && it.outcome != Outcome.Excused }
    val met = due.count { it.outcome == Outcome.Met }
    var picking by remember { mutableStateOf(false) }
    var archived by remember { mutableStateOf(false) }
    if (picking) PickDate(selected, { picking = false }, choose)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text("Habits", style = MaterialTheme.typography.headlineLarge.copy(
            brush = Brush.linearGradient(clockPalette(daylight).dial.take(2))),
            fontWeight = FontWeight.Black)
        Text(selected.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = colors.onSurfaceVariant)
    }
    WeekDock(selected, state.today, choose) { picking = true }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (due.isEmpty()) "No habits due" else "$met of ${due.size} goals met",
                Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium,
                color = colors.onBackground, fontWeight = FontWeight.Bold)
            Button(onClick = { actions.edit(selected, null) }, modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "New habit" }) { Text("+ Habit") }
        }
        if (cards.isEmpty()) {
            Surface(color = colors.surface, shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Start with one habit", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    Text("Choose a daily target to build a habit, or a limit to cut back. Pick the days that work for you.",
                        color = colors.onSurfaceVariant)
                    Text("Tap + Habit to get started.", color = colors.primary)
                }
            }
        }
        val archive = cards.filter { it.date >= it.rule.from && it.rule.mode == HabitMode.Archived }
        val others = cards.filter { !it.due && (it.rule.mode != HabitMode.Archived || it.date < it.rule.from) }
        cards.filter { it.due }.forEach { day ->
            key(day.id) { HabitCard(day, state.streaks[day.id], dark, day.id !in state.pending, actions) }
        }
        if (others.isNotEmpty()) {
            Text("Other habits", color = colors.onBackground, fontWeight = FontWeight.Bold)
            others.forEach { day ->
                key(day.id) { HabitCard(day, state.streaks[day.id], dark, false, actions) }
            }
        }
        if (archive.isNotEmpty()) {
            TextButton(onClick = { archived = !archived }) {
                Text(if (archived) "Hide archive" else "Archived (${archive.size})")
            }
            AnimatedVisibility(archived) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    archive.forEach { day -> HabitCard(day, state.streaks[day.id], dark, false, actions) }
                }
            }
        }
    }
}

/**
 * Displays current and best runs through today, while the weekly figures and editable
 * card follow [selected]. The calendar navigates without closing history. A future
 * revision remains visible even if today's check-in protected the old schedule.
 */
@Composable
private fun HabitHistory(
    state: HabitsState, habit: Habit, selected: LocalDate, dark: Boolean,
    actions: HabitActions, choose: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val day = habit.onDate(selected, state.today)
    val enabled = day.id !in state.pending
    val runs = state.streaks.getValue(day.id)
    val week = habit.week(selected, state.today)
    val latest = habit.rules.last()
    var picking by remember { mutableStateOf(false) }
    if (picking) PickDate(selected, { picking = false }, choose)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { picking = true }) {
                Text(selected.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy")), fontWeight = FontWeight.Bold)
            }
            TextButton(enabled = enabled, onClick = { actions.edit(selected, habit) }) { Text("Edit habit") }
        }
        HabitCard(day, null, dark, enabled, actions, detail = true)
        if (latest.from > selected) {
            Text("${latest.mode.name} from ${latest.from} · ${latest.name} · ${latest.goal.name} ${latest.target} ${latest.unit}",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Streaks through today", fontWeight = FontWeight.Bold)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Current  ${runs.current}", color = colors.primary, fontWeight = FontWeight.Black)
                    Text("Best  ${runs.best}", fontWeight = FontWeight.Black)
                }
                HorizontalDivider()
                val percent = week.percent?.let { "$it%" } ?: "No closed days"
                Text("Selected week · $percent", fontWeight = FontWeight.Bold)
                Text("${week.met} of ${week.eligible} met · ${week.unlogged} unlogged",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        HabitMonth(habit, selected, state.today, choose)
        Text("Tap a date to review or correct it. Missing past check-ins interrupt a streak. Rest days and excuses don’t.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Monday-first month view. Selecting a number changes the same date used by Day. Each
 * marker has a spoken outcome and a shape or symbol in addition to color. At large font
 * sizes the grid scrolls horizontally to keep two-digit dates legible on narrow devices.
 */
@Composable
private fun HabitMonth(habit: Habit, selected: LocalDate, today: LocalDate, choose: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val first = selected.withDayOfMonth(1)
    val offset = first.dayOfWeek.value - 1
    Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { choose(selected.minusMonths(1)) },
                    enabled = first.year > 1 || first.monthValue > 1,
                    modifier = Modifier.semantics { contentDescription = "Previous month" }) { Text("‹") }
                Text(first.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f),
                    textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                IconButton(onClick = { choose(selected.plusMonths(1)) },
                    enabled = first.year < 9999 || first.monthValue < 12,
                    modifier = Modifier.semantics { contentDescription = "Next month" }) { Text("›") }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxOf(maxWidth, 252.dp * LocalDensity.current.fontScale)
                Column(Modifier.horizontalScroll(rememberScrollState()).width(width)) {
                    Row {
                        repeat(7) { index ->
                            Text(first.plusDays(index - offset.toLong()).format(DateTimeFormatter.ofPattern("EEEEE")),
                                Modifier.weight(1f), textAlign = TextAlign.Center, color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    repeat((offset + first.lengthOfMonth() + 6) / 7) { row ->
                        Row {
                            repeat(7) { col ->
                                val number = row * 7 + col - offset + 1
                                if (number !in 1..first.lengthOfMonth()) Spacer(Modifier.weight(1f))
                                else {
                                    val date = first.withDayOfMonth(number)
                                    val status = habit.outcome(date, today)
                                    val active = selected == date
                                    val marker = when (status) {
                                        Outcome.Met -> "✓"
                                        Outcome.Missed -> "×"
                                        Outcome.Progress -> "…"
                                        Outcome.Unlogged -> "?"
                                        Outcome.Excused -> "–"
                                        Outcome.Upcoming -> "○"
                                        Outcome.Off -> ""
                                    }
                                    val color = when {
                                        active -> colors.onPrimary
                                        status == Outcome.Met -> colors.primary
                                        status == Outcome.Missed -> colors.error
                                        else -> colors.onSurfaceVariant
                                    }
                                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                        .background(if (active) colors.primary else colors.surface)
                                        .selectable(active, role = Role.Button) { choose(date) }
                                        .semantics {
                                            contentDescription = "History $date"
                                            stateDescription = status.label()
                                        }.heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center) {
                                        Text("$number", color = color, fontWeight = FontWeight.SemiBold)
                                        Text(marker, color = color, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Text("✓ Met   × Missed   ? Unlogged   – Excused   … In progress   ○ Upcoming",
                Modifier.padding(8.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
