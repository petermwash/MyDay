package com.nyoike.myday.day

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.agenda
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Presents the complete day's schedule, including tasks and continuations omitted from a
 * single clock face. Selection brings the matching item to the top without changing IDs.
 * Rows with the same title remain independent. The date is supplied by the caller's
 * transition, so an outgoing calendar page cannot display the next page's items.
 *
 * @param state Immutable schedule and selection. Filtering is cached by list and date.
 * @param date Day being rendered, which may be leaving the calendar.
 * @param heading Date or dashboard title.
 * @param dark Resolves the reference track accents.
 * @param select Expands an item or clears the existing selection.
 * @param edit Opens the original record, even from the continuation of a night activity.
 * @param toggle Changes completion across all projections.
 * @param actions Duplicate, reschedule and delete intents for the original row.
 * @param dailyHabits Shared due cards below the agenda, keyed to this panel’s own date.
 * @param modifier Parent constraints, including the split layout or slide animation.
 */
@Composable
internal fun AgendaPanel(
    state: DayUiState,
    date: LocalDate,
    heading: String,
    dark: Boolean,
    select: (String, LocalDate) -> Unit,
    edit: (PlanItem) -> Unit,
    toggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    actions: PlanActions = PlanActions(),
    dailyHabits: @Composable (LocalDate) -> Unit = {},
) {
    val agenda = remember(state.items, date) { state.items.agenda(date) }
    val format = timeFormat()
    val colors = MaterialTheme.colorScheme
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val scroll = rememberScrollState()
    val active = agenda.find { it.id == state.selectedId }
    LaunchedEffect(active?.id) { if (active != null) scroll.scrollTo(0) }
    Column(modifier.verticalScroll(scroll).padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(heading, fontSize = 22.sp, fontWeight = FontWeight.Black, color = colors.onBackground)
        if (state.completionFailed) {
            Text("Couldn’t update completion. Tap the checkbox to retry.",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
        }
        if (state.loading) {
            Text("Loading plans…", color = colors.onSurfaceVariant)
        } else if (state.loadFailed) {
            Text("Plans unavailable", color = colors.error)
        } else if (agenda.isEmpty()) {
            Text("No plans yet", color = colors.onSurfaceVariant)
        } else {
            Text("${agenda.count { it.done }} of ${agenda.size} complete",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            val ordered = if (active == null) agenda else listOf(active) + (agenda - active)
            ordered.forEach { item ->
                key(item.id) {
                    val chosen = item == active
                    val tint = item.activity?.track?.accent(dark) ?: colors.primary
                    val fill by animateColorAsState(
                        if (chosen) androidx.compose.ui.graphics.lerp(colors.surface, tint, 0.12f)
                        else colors.surface, label = "Selected card",
                    )
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(fill)
                            .animateContentSize().padding(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = item.done, enabled = item.id !in state.pending, onCheckedChange = { toggle(item.id) },
                                modifier = Modifier.semantics { contentDescription = "Complete ${item.title}" },
                            )
                            Column(
                                Modifier.weight(1f).clickable(role = Role.Button) { select(item.id, date) }
                                    .semantics { selected = chosen }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(item.title, fontWeight = FontWeight.Bold, color = colors.onSurface,
                                    textDecoration = if (item.done) TextDecoration.LineThrough else null)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(8.dp).background(tint, CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                    Text(item.timeCaption(date, format), style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant)
                                }
                            }
                            if (!stacked) AgendaCommands(item, item.id !in state.pending, edit, actions)
                        }
                        if (stacked) {
                            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                                AgendaCommands(item, item.id !in state.pending, edit, actions)
                            }
                        }
                        if (chosen) {
                            Text(item.notes.ifBlank { item.activity?.track?.name ?: "Task" },
                                color = colors.onSurface, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
            }
        }
        dailyHabits(date)
    }
}

/**
 * Keeps both controls available at all font scales. The parent moves them below the
 * title at larger sizes so a 320 dp phone can still show whole words.
 *
 * @param item The actual plan, never the clipped overnight projection.
 * @param enabled False while an operation on this ID awaits a commit.
 * @param edit Starts a complete edit with the same identity.
 * @param actions Additional commands exposed by the adjacent menu.
 */
@Composable
private fun AgendaCommands(item: PlanItem, enabled: Boolean, edit: (PlanItem) -> Unit, actions: PlanActions) {
    TextButton(
        onClick = { edit(item) }, enabled = enabled, contentPadding = PaddingValues(6.dp),
        modifier = Modifier.semantics { contentDescription = "Edit ${item.title}" },
    ) {
        Text("Edit")
    }
    PlanMenu(item, enabled, actions)
}

/**
 * Provides the text equivalent of an arc including overnight direction. Untimed tasks say
 * “Anytime”, timed tasks give their deadline, and a continuation names the previous day.
 *
 * @receiver Agenda record, always using its original boundaries.
 * @param day Currently viewed day.
 * @param format Device-selected 12 or 24 hour format.
 */
internal fun PlanItem.timeCaption(day: LocalDate, format: DateTimeFormatter): String {
    val zone = zoneId?.takeUnless { it == java.time.ZoneId.systemDefault().id }?.let { " · $it" }.orEmpty()
    val startLabel = startOffset?.let { " UTC${java.time.ZoneOffset.ofTotalSeconds(it)}" }.orEmpty()
    val endLabel = endOffset?.let { " UTC${java.time.ZoneOffset.ofTotalSeconds(it)}" }.orEmpty()
    val slot = activity ?: return due?.let { "Due ${it.format(format)}$startLabel$zone" } ?: "Anytime"
    val prefix = if (day > date) "Yesterday " else ""
    val suffix = if (slot.nextDay && day == date) " +1 day" else ""
    return "${slot.track.name} · $prefix${slot.start.format(format)}$startLabel – ${slot.end.format(format)}$endLabel$suffix$zone"
}

/** Shared Add button with an accessible name on the calendar and clock, even on empty days. */
@Composable
internal fun AddPlanButton(open: () -> Unit) {
    Button(onClick = open, modifier = Modifier.heightIn(min = 48.dp).semantics {
        contentDescription = "Add plan"
    }, contentPadding = PaddingValues(horizontal = 16.dp)) {
        Text("+ Add", fontWeight = FontWeight.Bold)
    }
}
