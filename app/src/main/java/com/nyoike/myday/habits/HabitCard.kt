package com.nyoike.myday.habits

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.nyoike.myday.R
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.stage
import com.nyoike.myday.habits.model.*
import com.nyoike.myday.ui.theme.clockPalette
import java.time.LocalDate

/**
 * Immutable event bindings shared by Day, previews and the full tracker.
 * @property navigate Opens the list, drills into one stable identity or returns to Day.
 * @property record Replaces the selected observation, with null meaning clear.
 * @property edit Starts a definition or revises the latest schedule for a parent.
 * @property adjust Opens a pinned correction sheet for this date and observation.
 * @property retry Reconnects the failed Room stream.
 */
internal class HabitActions(
    val navigate: (Boolean, String?) -> Unit,
    val record: (HabitDay, CheckIn?) -> Unit,
    val edit: (LocalDate, Habit?) -> Unit,
    val retry: () -> Unit,
    val adjust: (HabitDay) -> Unit = {},
)

/** Plain-language text accompanies every marker, including unknown and excluded dates. */
internal fun Outcome.label(): String = when (this) {
    Outcome.Off -> "Off schedule"
    Outcome.Upcoming -> "Upcoming"
    Outcome.Unlogged -> "Unlogged"
    Outcome.Progress -> "In progress"
    Outcome.Met -> "Met"
    Outcome.Missed -> "Missed"
    Outcome.Excused -> "Excused"
}

/**
 * Uses the clock sweep to display [fraction] of a turn clockwise from twelve o'clock.
 * A retargetable spring moves the arc and draws a tick only for confirmed success.
 * The enclosing control supplies the equivalent spoken state, including a zero limit.
 */
@Composable
internal fun ProgressRing(fraction: Float, dark: Boolean, diameter: Dp) {
    val progress by animateFloatAsState(fraction, spring(0.8f, 180f), label = "Confirmed progress")
    val palette = clockPalette(if (dark) 0f else 1f)
    val track = MaterialTheme.colorScheme.outlineVariant
    val foreground = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(diameter).padding(3.dp)) {
        val width = size.width * 0.12f
        drawCircle(track, style = Stroke(width))
        if (progress > 0f) drawArc(Brush.sweepGradient(palette.dial), -90f,
            360f * progress.coerceIn(0f, 1f), false, style = Stroke(width, cap = StrokeCap.Round))
        if (fraction >= 1f && progress > 0.85f) {
            val side = size.width
            val joint = Offset(side * 0.44f, side * 0.65f)
            drawLine(foreground, Offset(side * 0.29f, side * 0.49f), joint, width, StrokeCap.Round)
            drawLine(foreground, joint, Offset(side * 0.73f, side * 0.35f), width, StrokeCap.Round)
        }
    }
}

/** Counts only scheduled, non-excused habits for the date displayed beside the Day clock. */
@Composable
internal fun HabitShortcut(state: HabitsState, date: LocalDate, dark: Boolean, open: () -> Unit) {
    val cards = state.due(date).filter { it.outcome != Outcome.Excused }
    val met = cards.count { it.outcome == Outcome.Met }
    val status = when {
        state.failed -> "Habits unavailable"
        state.loading -> "Loading habits"
        cards.isEmpty() -> "No habits due"
        else -> "$met of ${cards.size} habits met"
    }
    Surface(onClick = open, shape = CircleShape, color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = status }) {
        Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cards.isEmpty()) {
                Icon(painterResource(R.drawable.ic_habits), null, Modifier.size(24.dp).padding(1.dp),
                    tint = MaterialTheme.colorScheme.primary)
            } else {
                ProgressRing(met.toFloat() / cards.size, dark, 24.dp)
            }
            Text("Habits", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Appends only due cards. The calendar's outgoing page keeps its own [date] until the slide ends. */
@Composable
internal fun DailyHabits(state: HabitsState, date: LocalDate, dark: Boolean, actions: HabitActions) {
    val due = state.due(date)
    if (due.isEmpty()) return
    Text("Daily habits", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black,
        color = MaterialTheme.colorScheme.onBackground)
    due.forEach { day ->
        key(day.id, date) {
            HabitCard(day, state.streaks[day.id], dark, day.id !in state.pending, actions)
        }
    }
}

/** Gives a useful reason for non-scheduled cards, including a planned future start. */
internal fun HabitDay.status(): String = when {
    due -> outcome.label()
    date < rule.from -> "Starts ${rule.from}"
    rule.mode != HabitMode.Active -> rule.mode.name
    rule.end != null && date > rule.end -> "Ended ${rule.end}"
    else -> "Rest day"
}

/**
 * Binds one [day] to the same controls on both screens. Tapping the heading opens
 * history. Disabled and future dates keep their explanations visible. A limit always
 * has a separate occurrence action, including after confirmation, so a later slip
 * can invalidate a success. The adjustment dialog can correct any previous count.
 *
 * @param streaks Confirmed runs through today. The detail screen displays them separately.
 * @param dark Chooses the original ring palette.
 * @param enabled False while this ID is awaiting a commit.
 * @param actions ViewModel operations using this exact date and expected observation.
 * @param detail Removes the redundant history navigation in the full-month view.
 */
@Composable
internal fun HabitCard(
    day: HabitDay, streaks: Streaks?, dark: Boolean, enabled: Boolean, actions: HabitActions,
    detail: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val build = day.rule.goal == Goal.Build
    val met = day.outcome == Outcome.Met
    val excused = day.outcome == Outcome.Excused
    val fraction = when {
        met -> 1f
        build && day.writable && !excused -> day.count.toFloat() / day.rule.target
        else -> 0f
    }
    val tint by animateColorAsState(when {
        day.outcome == Outcome.Missed -> colors.error
        met -> colors.primary
        else -> colors.onSurfaceVariant
    }, tween(300), label = "Daily outcome")
    val name = day.rule.name
    val caption = if (build) "Build" else "Break"
    val target = "${day.rule.target} ${day.rule.unit}".trim()
    val description = when {
        !build -> "$caption · Limit $target" + day.log?.count?.let { " · $it logged" }.orEmpty()
        day.log?.count != null -> "$caption · ${day.count} of $target"
        day.rule.target == 1 && day.rule.unit.isBlank() -> "Build · Once a day"
        else -> "$caption · Target $target"
    }
    Surface(shape = RoundedCornerShape(24.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
            val header = if (detail) Modifier else Modifier.clickable(
                role = Role.Button, onClickLabel = "View history for $name",
            ) { actions.navigate(true, day.id) }.semantics { contentDescription = "History for $name" }
            Row(Modifier.fillMaxWidth().then(header).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProgressRing(fraction, dark, 38.dp)
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    val run = if (detail || !day.writable || excused || streaks == null ||
                        streaks.current == 0) ""
                        else "  ·  ${streaks.current} in a row"
                    Text(day.status() + run, color = tint, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.labelLarge)
                }
                if (!detail) Text("›", style = MaterialTheme.typography.headlineSmall, color = colors.primary)
            }
            if (day.writable) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (excused) {
                        TextButton(onClick = { actions.record(day, day.log?.unexcused()) }, enabled = enabled) {
                            Text("Remove excuse")
                        }
                    } else {
                        if (!met && (build || day.count <= day.rule.target)) {
                            val action = if (!build) "Stayed within limit" else if (day.rule.target == 1) "Done" else "Goal met"
                            Button(onClick = { actions.record(day, day.complete()) }, enabled = enabled,
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier.semantics { contentDescription = "$action for $name" }) {
                                Text(action)
                            }
                        }
                        if (!build || day.rule.target > 1) {
                            TextButton(onClick = { actions.record(day, CheckIn(day.count + 1)) },
                                enabled = enabled && day.count < 999_999,
                                modifier = Modifier.semantics { contentDescription = "Log one for $name" }) {
                                Text(if (build) "+1" else "Log +1")
                            }
                        }
                        TextButton(onClick = { actions.adjust(day) }, enabled = enabled,
                            modifier = Modifier.semantics { contentDescription = "Adjust $name" }) { Text("Adjust") }
                    }
                }
            }
        }
    }
}

/**
 * Hosts corrections above the entire destination, keeping the originating Day row
 * independent of sheet measurement and focus. The same four staggered stages as the
 * planner animate the identity, numeric field, alternative actions and submit button.
 *
 * @param state Holds the pinned observation and input, surviving date changes or rotation.
 * @param change Sends raw digits to the ViewModel for validation.
 * @param close Requests dismissal with dirty checking.
 * @param discard Resolves a pending confirmation.
 * @param submit Receives one absolute replacement or null to clear this date.
 */
@Composable
internal fun AdjustCheckIn(
    state: HabitsState, change: (String) -> Unit, close: () -> Unit, discard: (Boolean) -> Unit,
    submit: (HabitDay, CheckIn?) -> Unit,
) {
    AnimatedEditor(state.adjustment, close, { it.discard }, discard) { draft, groups, modifier ->
        val day = draft.day
        val count = draft.text.toIntOrNull()
        val enabled = day.id !in state.pending && !state.loading && !state.failed && day.date <= state.today
        Surface(modifier, shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.stage(groups[0])) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(day.rule.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Black)
                        TextButton(onClick = close) { Text("Cancel") }
                    }
                    Text(day.date.toString())
                }
                Column(Modifier.stage(groups[1])) {
                    OutlinedTextField(draft.text, change, label = { Text(day.rule.unit.ifBlank { "Total" }) },
                        enabled = enabled, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("habit-count"))
                    if (day.rule.goal == Goal.Break) Text("Confirm the limit separately after changing your total.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(Modifier.stage(groups[2])) {
                    TextButton(enabled = enabled, onClick = { submit(day, day.excuse()) }) { Text("Excuse this day") }
                    if (day.log != null) TextButton(enabled = enabled, onClick = { submit(day, null) }) {
                        Text("Clear check-in")
                    }
                }
                Column(Modifier.stage(groups[3])) {
                    draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.failed) Text("Close this sheet and retry loading habits.", color = MaterialTheme.colorScheme.error)
                    Button(enabled = enabled && count != null && count != day.log?.count,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        onClick = { submit(day, CheckIn(count)) }) { Text("Save total") }
                }
            }
        }
    }
}
