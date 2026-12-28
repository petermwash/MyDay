package com.nyoike.myday.day

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nyoike.myday.day.model.PlannerDraft
import com.nyoike.myday.day.model.offsets
import com.nyoike.myday.day.model.elapsedMinutes
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Provides one time format for the clock, agenda, deadline and interval controls.
 * Static previews use 24-hour values. A live host follows Android's time preference.
 */
@Composable
internal fun timeFormat(): DateTimeFormatter {
    val military = LocalInspectionMode.current || DateFormat.is24HourFormat(LocalContext.current)
    return remember(military) { DateTimeFormatter.ofPattern(if (military) "HH:mm" else "h:mm a") }
}

/**
 * Opens the themed month grid with year navigation and direct date entry.
 * Material's UTC milliseconds encode calendar days. Using UTC in both directions avoids
 * moving a selected midnight into the preceding day for users west of Greenwich.
 *
 * @param date Day to show initially.
 * @param close Removes this dialog after either confirmation or cancellation.
 * @param choose Receives only a confirmed calendar day, independent of the current time zone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickDate(date: LocalDate, close: () -> Unit, choose: (LocalDate) -> Unit) {
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = 1..9999,
    )
    DatePickerDialog(
        onDismissRequest = close,
        confirmButton = {
            TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let { choose(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                close()
            }) { Text("Set date") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    ) {
        DatePicker(state = picker, modifier = Modifier.verticalScroll(rememberScrollState()))
    }
}

/**
 * Renders an optional task deadline or two independently editable activity boundaries.
 * The vertical ribbon moves both boundaries together. Direct entry preserves exact minutes.
 *
 * @param draft Current local times, mode and explicit next-day choice.
 * @param accent Animated track color used for the ribbon and markers.
 * @param change Sends transformations to the sole editor owner, including switch changes.
 */
@Composable
internal fun TimeControls(
    draft: PlannerDraft,
    accent: Color,
    change: ((PlannerDraft) -> PlannerDraft) -> Unit,
) {
    val format = timeFormat()
    var editEnd by remember { mutableStateOf<Boolean?>(null) }
    if (!draft.timed) {
        TimeOption("Due time", draft.hasDue) { on -> change { it.copy(hasDue = on) } }
    }
    if (draft.timed || draft.hasDue) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (draft.timed) TimeRibbon(draft, accent, change)
            Column(Modifier.weight(1f)) {
                TimeField(if (draft.timed) "Start" else "Due", draft.start.format(format)) { editEnd = false }
                if (draft.timed) {
                    TimeField("End", draft.end.format(format)) { editEnd = true }
                    TimeOption("Next day", draft.nextDay) { on -> change { it.copy(nextDay = on) } }
                    val duration = draft.elapsedMinutes()
                    if (duration != null && draft.minutes() in 1..1440) {
                        Text("Duration  ·  ${duration / 60} h ${duration % 60} min",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (draft.timed || draft.hasDue) {
        if (draft.zoneId != java.time.ZoneId.systemDefault().id ||
            draft.offsets(false).size != 1 || (draft.timed && draft.offsets(true).size != 1)) {
            Text("Time zone · ${draft.zoneId}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OccurrencePicker(draft, false, change)
        if (draft.timed) OccurrencePicker(draft, true, change)
    }
    editEnd?.let { end ->
        PickTime(if (end) draft.end else draft.start, { editEnd = null }) { value ->
            change { if (end) it.copy(end = value) else it.copy(start = value) }
        }
    }
}

/**
 * Gives the entire row a single switch role, including its caption and visual indicator.
 *
 * @param name Visible and spoken purpose.
 * @param checked Current draft setting.
 * @param change Receives the next setting once per tap.
 */
@Composable
private fun TimeOption(name: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

/** Opens precise input for [label] when the user activates its current formatted [time]. */
@Composable
private fun TimeField(label: String, time: String, open: () -> Unit) {
    TextButton(onClick = open, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(label)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(time, fontWeight = FontWeight.Bold, fontSize = 21.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * Uses Material's hour and minute fields rather than restricting input to ribbon increments.
 *
 * @param initial Wall time for just one boundary.
 * @param close Removes the picker without changing the parent on cancellation.
 * @param choose Receives the confirmed time at minute precision.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickTime(initial: LocalTime, close: () -> Unit, choose: (LocalTime) -> Unit) {
    val picker = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Choose time") },
        text = { TimeInput(state = picker) },
        confirmButton = { TextButton(onClick = {
            choose(LocalTime.of(picker.hour, picker.minute))
            close()
        }) { Text("Set time") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

/**
 * A 64 dp hit area surrounds the slim vertical time ribbon. The drag accumulates pixels
 * instead of rounding each movement individually. Each quarter of an hour moves the block
 * by one stop. Wrapped ends draw a second piece at the top of the next day.
 *
 * @param draft Latest start and duration. The pointer handler survives recomposition.
 * @param accent Track-specific fill supplied by the editor.
 * @param change Applies the snapped start and derived end. Accessibility progress actions
 * use the same transformation and the buttons alongside it offer minute-level precision.
 */
@Composable
private fun TimeRibbon(
    draft: PlannerDraft,
    accent: Color,
    change: ((PlannerDraft) -> PlannerDraft) -> Unit,
) {
    val latest by rememberUpdatedState(draft)
    val send by rememberUpdatedState(change)
    val rail = MaterialTheme.colorScheme.outlineVariant
    val text = draft.start.format(timeFormat())
    Canvas(
        Modifier.size(width = 64.dp, height = 172.dp).testTag("ribbon").semantics {
            contentDescription = "Move activity in 15 minute steps"
            stateDescription = text
            progressBarRangeInfo = ProgressBarRangeInfo(
                (draft.start.toSecondOfDay() / 900f).coerceAtMost(95f), 0f..95f, 94,
            )
            setProgress { step ->
                change { it.movedTo(step.roundToInt()) }
                true
            }
        }.pointerInput(Unit) {
            var position = 0f
            detectVerticalDragGestures(
                onDragStart = { position = latest.start.toSecondOfDay() / 900f },
            ) { event, delta ->
                event.consume()
                position = (position + delta * 96 / size.height).coerceIn(0f, 95f)
                val step = position.roundToInt()
                send { it.movedTo(step) }
            }
        },
    ) {
        val x = center.x - 6.dp.toPx()
        val top = 8.dp.toPx()
        val h = size.height - top * 2
        val first = draft.start.toSecondOfDay() / 86400f
        val last = first + draft.minutes().coerceIn(0, 1440) / 1440f
        val width = 5.dp.toPx()
        drawLine(rail, Offset(x, top), Offset(x, top + h), width, StrokeCap.Round)
        repeat(5) {
            val y = top + it * h / 4
            drawLine(rail, Offset(x - 12.dp.toPx(), y), Offset(x - 6.dp.toPx(), y), 1.dp.toPx())
        }
        drawLine(accent, Offset(x, top + first * h), Offset(x, top + minOf(1f, last) * h), width, StrokeCap.Round)
        if (last > 1f) drawLine(accent, Offset(x, top), Offset(x, top + (last - 1f) * h), width, StrokeCap.Round)
        drawCircle(accent, 7.dp.toPx(), Offset(x, top + first * h))
    }
}

/**
 * Requests an explicit occurrence only for a repeated local time. Offset order is the
 * chronological order of the two instants. Both choices have full-width touch targets.
 *
 * @param draft Current time, date, zone and previously chosen offsets.
 * @param end True for the exclusive end, false for the start or a task deadline.
 * @param change Applies just the chosen offset, retaining the other boundary.
 */
@Composable
private fun OccurrencePicker(
    draft: PlannerDraft, end: Boolean, change: ((PlannerDraft) -> PlannerDraft) -> Unit,
) {
    val choices = draft.offsets(end)
    if (choices.size < 2) return
    val label = if (end) "End" else if (draft.timed) "Start" else "Due"
    val selected = if (end) draft.endOffset else draft.startOffset
    choices.forEachIndexed { index, offset ->
        val occurrence = if (index == 0) "first" else "second"
        val name = "$label · $occurrence · UTC${offset.id}"
        FilterChip(
            selected = selected == offset.totalSeconds,
            onClick = {
                change { if (end) it.copy(endOffset = offset.totalSeconds)
                    else it.copy(startOffset = offset.totalSeconds) }
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primary,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
            ),
            label = { Text(name) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
    }
}
