package com.nyoike.myday.habits

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.PickDate
import com.nyoike.myday.day.blockWhen
import com.nyoike.myday.day.stage
import com.nyoike.myday.habits.model.*
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * Connects the recoverable schedule draft to the planner's spring and reverse stagger.
 * The host supplies all commands. Closing a modified draft requests a discard decision.
 *
 * @param form Null after a confirmed save or dismissal.
 * @param change Applies an edit to the most recent fields.
 * @param close Handles Back and backdrop taps.
 * @param discard Resolves the confirmation with true to discard.
 * @param save Submits the form, keeping it visible until Room acknowledges the write.
 */
@Composable
internal fun HabitEditor(
    form: HabitEditorState?, change: ((HabitDraft) -> HabitDraft) -> Unit,
    close: () -> Unit, discard: (Boolean) -> Unit, save: () -> Unit,
) {
    AnimatedEditor(form, close, { it.discard }, discard) { visible, groups, modifier ->
        HabitSheet(visible, groups, change, close, save, modifier)
    }
}

/**
 * Four staggered groups expose identity, target, schedule and the fixed submit action.
 * Scrolling keeps the keyboard from covering weekday and date controls. The accent
 * follows goal changes for 400 ms, independent of the sheet's entrance progress.
 *
 * @param form Immutable fields and any validation error returned by the ViewModel.
 * @param groups Four animation channels shared with the plan editor.
 * @param change Stateless field transformation applied by the ViewModel.
 * @param close Requests cancellation using the same path as Back.
 * @param save Receives a single submit action after focus has been cleared.
 * @param modifier Bounds, input guard and translation set by the parent dialog.
 */
@Composable
internal fun HabitSheet(
    form: HabitEditorState, groups: List<Animatable<Float, AnimationVector1D>>,
    change: ((HabitDraft) -> HabitDraft) -> Unit, close: () -> Unit, save: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = form.draft
    val colors = MaterialTheme.colorScheme
    val build = draft.goal == Goal.Build
    val accent by animateColorAsState(if (build) colors.primary else colors.error,
        tween(400), label = "Habit goal glow")
    val focus = LocalFocusManager.current
    val editing = form.before != null
    Surface(modifier, shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), color = colors.surface) {
        Column(Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.13f), Color.Transparent)))
            .padding(horizontal = 20.dp, vertical = 14.dp)) {
            Column(Modifier.weight(1f, fill = false).blockWhen(form.saving).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.stage(groups[0]), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (editing) "Edit habit" else "New habit", Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                        TextButton(onClick = close, enabled = !form.saving) { Text("Cancel") }
                    }
                    OutlinedTextField(draft.name, { value -> change { it.copy(name = value) } },
                        Modifier.fillMaxWidth().testTag("habit-name"), singleLine = true,
                        label = { Text("Habit name") }, placeholder = { Text("e.g. Morning walk") })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Goal.entries.forEach { goal ->
                            FilterChip(draft.goal == goal, onClick = {
                                if (goal != draft.goal) change {
                                    it.copy(goal = goal, target = if (goal == Goal.Build) "1" else "0")
                                }
                            }, label = { Text(if (goal == Goal.Build) "Build" else "Break or reduce") })
                        }
                    }
                }
                Column(Modifier.stage(groups[1]), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(draft.target, { value -> change { it.copy(target = value) } },
                        Modifier.fillMaxWidth().testTag("habit-target"), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(if (build) "Daily target" else "Daily limit") })
                    Text(if (build) "Use 1 for a simple daily check-in."
                        else "Use 0 to stop entirely. Confirm each day you stay within your limit.",
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(draft.unit, { value -> change { it.copy(unit = value) } },
                        Modifier.fillMaxWidth().testTag("habit-unit"), singleLine = true,
                        label = { Text("Unit (optional)") }, placeholder = { Text("minutes, pages, cups") })
                }
                Column(Modifier.stage(groups[2]), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Repeat on", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DayOfWeek.entries.forEach { weekday ->
                            val selected = weekday in draft.weekdays
                            FilterChip(selected, onClick = {
                                change { it.copy(weekdays = if (selected) it.weekdays - weekday else it.weekdays + weekday) }
                            }, label = { Text(weekday.getDisplayName(TextStyle.SHORT, Locale.getDefault())) },
                                modifier = Modifier.semantics {
                                    contentDescription = weekday.getDisplayName(TextStyle.FULL, Locale.getDefault())
                                })
                        }
                    }
                    if (editing) {
                        Text("Schedule", fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HabitMode.entries.forEach { mode ->
                                FilterChip(draft.mode == mode, onClick = { change { it.copy(mode = mode) } },
                                    label = { Text(mode.name) })
                            }
                        }
                        Text("Changes start on the effective date. Earlier results stay intact.",
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    HabitDates(form, change)
                }
            }
            Column(Modifier.stage(groups[3]).padding(top = 8.dp)) {
                form.error?.let {
                    Text(it, color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Button(onClick = { focus.clearFocus(); save() }, enabled = !form.saving && (!editing || draft != form.initial),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save-habit")) {
                    Text(if (form.saving) "Saving…" else if (editing) "Save changes" else "Add habit",
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Reuses Day's UTC-safe material picker for both inclusive endpoints. Clearing the
 * end date keeps the schedule open. A new revision explains its earliest safe start.
 */
@Composable
private fun HabitDates(form: HabitEditorState, change: ((HabitDraft) -> HabitDraft) -> Unit) {
    val draft = form.draft
    var start by remember { mutableStateOf(false) }
    var end by remember { mutableStateOf(false) }
    if (start) PickDate(draft.from, { start = false }) { day -> change { it.copy(from = day) } }
    if (end) PickDate(draft.end ?: draft.from, { end = false }) { day -> change { it.copy(end = day) } }
    val label = if (form.before == null) "Starts" else "Effective"
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { start = true }) { Text("$label ${draft.from}") }
        OutlinedButton(onClick = { end = true }) { Text(draft.end?.let { "Ends $it" } ?: "Set end date") }
        if (draft.end != null) TextButton(onClick = { change { it.copy(end = null) } }) { Text("Remove end") }
    }
    form.earliest?.let {
        Text("Earliest change · $it", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
