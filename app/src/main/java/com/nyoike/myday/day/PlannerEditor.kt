package com.nyoike.myday.day

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nyoike.myday.day.model.*
import com.nyoike.myday.ui.theme.Ink
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Holds the last visible form only while its exit is drawing. The ViewModel has already
 * accepted the save or discard. The modal owns focus and blocks underlying navigation.
 *
 * @param session Null when closed. A restored draft is treated like a new entrance.
 * @param items Room window around the draft date, null if conflict checks failed.
 * @param dark Selects the reference category accents.
 * @param change Applies a field transformation to the ViewModel's latest draft.
 * @param close Requests cancellation, which may first require confirmation.
 * @param discard Resolves that confirmation, true to discard.
 * @param save Submits once without waiting on the exit animation.
 */
@Composable
fun PlannerEditor(
    session: EditorState?,
    items: List<PlanItem>?,
    dark: Boolean,
    change: ((PlannerDraft) -> PlannerDraft) -> Unit,
    close: () -> Unit,
    discard: (Boolean) -> Unit,
    save: () -> Unit,
) {
    AnimatedEditor(session, close, { it.confirmDiscard }, discard) { visible, groups, modifier ->
        EditorSheet(visible, items, dark, groups, change, close, save, modifier)
    }
}

/**
 * Shared modal motion for plans and habits. Retain the last non-null [session] during
 * the reverse stagger, blocking input to the outgoing sheet. A reopened sheet resumes
 * from its current spring positions. Disabled system motion snaps all groups together.
 *
 * @param close Requests dismissal through the owning ViewModel, including backdrop taps.
 * @param confirming Whether the visible session requires a discard decision.
 * @param discard Resolves the decision without starting another save.
 * @param content Receives the visible fields, four staggered groups and translated sheet bounds.
 */
@Composable
internal fun <T : Any> AnimatedEditor(
    session: T?, close: () -> Unit, confirming: (T) -> Boolean, discard: (Boolean) -> Unit,
    content: @Composable (T, List<Animatable<Float, AnimationVector1D>>, Modifier) -> Unit,
) {
    var retained by remember { mutableStateOf<T?>(null) }
    val visible = session ?: retained ?: return
    SideEffect { if (session != null) retained = session }
    val open = session != null
    val preview = LocalInspectionMode.current
    val container = remember { Animatable(if (preview) 1f else 0f) }
    val groups = remember { List(4) { Animatable(if (preview) 1f else 0f) } }
    LaunchedEffect(open) {
        if (preview || !ValueAnimator.areAnimatorsEnabled()) {
            container.snapTo(if (open) 1f else 0f)
            groups.forEach { it.snapTo(container.value) }
        } else {
            coroutineScope {
                launch {
                    if (open) container.animateTo(1f, spring(0.8f, 250f))
                    else {
                        delay(100)
                        container.animateTo(0f, tween(250))
                    }
                }
                groups.forEachIndexed { index, group ->
                    launch {
                        if (open) {
                            delay(60L + index * 40L)
                            group.animateTo(1f, spring(0.6f, 150f))
                        } else {
                            delay((3 - index) * 30L)
                            group.animateTo(0f, tween(200))
                        }
                    }
                }
            }
        }
        if (!open) retained = null
    }
    Dialog(
        onDismissRequest = { if (open) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Ink.copy(alpha = 0.24f * container.value.coerceIn(0f, 1f)))
                .safeDrawingPadding().imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // A sibling backdrop keeps the ribbon and field descriptions independently accessible.
            Box(Modifier.matchParentSize().pointerInput(open) {
                detectTapGestures { if (open) close() }
            })
            content(
                visible, groups,
                Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .graphicsLayer {
                        translationY = size.height * (1f - container.value)
                        alpha = container.value.coerceIn(0f, 1f)
                    }.blockWhen(!open),
            )
        }
        if (confirming(visible) && open) {
            AlertDialog(
                onDismissRequest = { discard(false) },
                title = { Text("Discard changes?") },
                text = { Text("Your unsaved changes will be lost.") },
                confirmButton = { TextButton(onClick = { discard(true) }) { Text("Discard") } },
                dismissButton = { TextButton(onClick = { discard(false) }) { Text("Keep editing") } },
            )
        }
    }
}

/**
 * Applies the recovered stagger to one group. Translation follows density, alpha is
 * clamped during spring overshoot and a fully hidden group cannot receive a tap.
 *
 * @receiver The parent layout's group modifier.
 * @param progress Independently cancellable spring owned by the dialog.
 */
internal fun Modifier.stage(progress: Animatable<Float, AnimationVector1D>): Modifier =
    blockWhen(progress.value <= 0f).graphicsLayer {
        translationY = 20.dp.toPx() * (1f - progress.value)
        alpha = progress.value.coerceIn(0f, 1f)
    }

/**
 * Draws the modal's four groups. Fields scroll independently of the save action so a
 * keyboard or narrow window cannot hide submission. Its content is also previewable
 * without a platform dialog. Category glow follows the current draft with a 400 ms tween.
 *
 * @param session The currently rendered fields, errors and edit mode.
 * @param items Nearby items for overlap checks. Null indicates an unavailable check.
 * @param dark Resolves light and dark category colors.
 * @param groups Four motion values for text, category, timing and submission.
 * @param change Sends edits upward without storing another copy of field values.
 * @param close Requests dismissal via the host.
 * @param save Commits valid data after dismissing the input method.
 * @param modifier Outer sheet bounds, exit guard and vertical motion.
 */
@Composable
internal fun EditorSheet(
    session: EditorState,
    items: List<PlanItem>?,
    dark: Boolean,
    groups: List<Animatable<Float, AnimationVector1D>>,
    change: ((PlannerDraft) -> PlannerDraft) -> Unit,
    close: () -> Unit,
    save: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = session.draft
    val palette = MaterialTheme.colorScheme
    val accent by animateColorAsState(
        if (draft.timed) draft.track.accent(dark) else palette.primary, tween(400), label = "Category glow",
    )
    val foreground = if (draft.timed) draft.track.foreground() else palette.onPrimary
    val focus = LocalFocusManager.current
    var pickingDate by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val moving = session.mode == EditorMode.Reschedule
    val invalidTitle = session.attempted && draft.title.isBlank()
    LaunchedEffect(session.attempted, invalidTitle, draft.timeError()) {
        if (invalidTitle) scroll.scrollTo(0)
        else if (session.attempted && draft.timeError() != null) scroll.scrollTo(scroll.maxValue)
    }
    val overlaps = remember(items, draft) {
        val item = draft.itemOrNull()
        item != null && items?.any { item.overlaps(it) } == true
    }
    Surface(
        modifier = modifier, color = if (dark) Color(0xFF16161A) else Color.White,
        contentColor = palette.onSurface,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
    ) {
        Column(
            Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.13f), Color.Transparent)))
                .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 16.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).blockWhen(session.saving).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.stage(groups[0]), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val heading = when (session.mode) {
                            EditorMode.Edit -> "Edit plan"
                            EditorMode.Create -> "New plan"
                            EditorMode.Reschedule -> "Reschedule"
                            EditorMode.Duplicate -> "Duplicate plan"
                        }
                        Text(heading,
                            Modifier.weight(1f), fontWeight = FontWeight.Black, fontSize = 24.sp)
                        TextButton(onClick = close, enabled = !session.saving) { Text("Cancel") }
                    }
                    if (moving) {
                        Text(draft.title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        val original = requireNotNull(session.original)
                        val originalDay = original.date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy"))
                        Text("From $originalDay\n${original.timeCaption(original.date, timeFormat())}",
                            color = palette.onSurfaceVariant)
                    } else {
                        Row(Modifier.fillMaxWidth().clip(CircleShape).background(palette.background).padding(4.dp)) {
                            listOf(true, false).forEach { timed ->
                                val active = timed == draft.timed
                                val fill by animateColorAsState(
                                    if (active) palette.surface else Color.Transparent, label = "Item type",
                                )
                                Box(
                                    Modifier.weight(1f).clip(CircleShape).background(fill)
                                        .selectable(active, role = Role.RadioButton) {
                                            change { it.copy(timed = timed) }
                                        }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (timed) "Activity" else "Task",
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = draft.title, onValueChange = { v -> change { it.copy(title = v) } },
                            label = { Text("Title") }, minLines = 1, maxLines = 3, isError = invalidTitle,
                            shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().testTag("title"),
                        )
                        if (invalidTitle) Text("Enter a title.", color = palette.error)
                        OutlinedTextField(
                            value = draft.notes, onValueChange = { v -> change { it.copy(notes = v) } },
                            label = { Text("Notes (optional)") }, maxLines = 4,
                            shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().testTag("notes"),
                        )
                    }
                }
                Column(Modifier.stage(groups[1]), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (moving || session.mode == EditorMode.Duplicate) {
                        QuickDates(draft.date, session.initial.date) { date -> change { it.copy(date = date) } }
                    }
                    OutlinedButton(
                        onClick = { focus.clearFocus(); pickingDate = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plan-date"),
                    ) {
                        Text(draft.date.format(DateTimeFormatter.ofPattern("EEE, d MMMM yyyy")))
                    }
                    if (draft.timed && !moving) CategoryPills(draft.track, dark) { track -> change { it.copy(track = track) } }
                }
                Column(Modifier.stage(groups[2]).animateContentSize()) {
                    TimeControls(draft, accent, change)
                    draft.timeError()?.let {
                        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.error)
                    }
                    if (draft.timed && items == null) Text("Couldn’t check for overlaps.", color = palette.error)
                    if (overlaps) Text("Overlaps another activity. Both can be saved.", color = palette.onSurface)
                }
            }
            Column(Modifier.stage(groups[3]), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.animation.AnimatedVisibility(session.saveFailed) {
                    Text(if (session.conflict) "The original changed. Save your draft as a separate plan."
                        else "Couldn’t save on this device. Your changes are still here.",
                        Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium, color = palette.error)
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { focus.clearFocus(); save() },
                    enabled = !session.saving && (!moving || draft != session.initial),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("save"),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = foreground),
                ) {
                    val label = when {
                        session.saving -> "Saving…"
                        session.conflict -> "Save as new plan"
                        session.saveFailed -> "Retry save"
                        moving -> "Reschedule plan"
                        session.mode == EditorMode.Duplicate -> "Add copy"
                        session.mode == EditorMode.Edit -> "Save changes"
                        draft.timed -> "Add activity"
                        else -> "Add task"
                    }
                    Text(label, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
        }
    }
    if (pickingDate) PickDate(draft.date, { pickingDate = false }) { date ->
        change { it.copy(date = date) }
    }
}

/** Returns the original glow color for this track on the [dark] or light editor surface. */
internal fun Track.accent(dark: Boolean): Color = when (this) {
    Track.Focus -> if (dark) Color(0xFF9142CE) else Color(0xFF5A189A)
    Track.Collaboration -> if (dark) Color(0xFFF4A261) else Color(0xFFE76F51)
    Track.Rest -> if (dark) Color(0xFF00B8FF) else Color(0xFF2A9D8F)
}

/** Selects legible text on each solid accent, including the lighter orange and teal fills. */
internal fun Track.foreground(): Color = if (this == Track.Focus) Color.White else Ink

/**
 * Expands the selected category into the remaining width. Unselected color dots retain
 * 48 dp hit targets and announce their names and selected state to assistive technology.
 *
 * @param selected Active track whose full title is shown.
 * @param dark Current theme for the reference palette.
 * @param choose Receives exactly one category on each activation.
 */
@Composable
private fun CategoryPills(selected: Track, dark: Boolean, choose: (Track) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Track.entries.forEach { track ->
            val active = track == selected
            val expansion by animateFloatAsState(
                if (active) 1f else 0f, spring(0.7f, 150f), label = "Category width",
            )
            val dot = track.accent(dark)
            val fill by animateColorAsState(if (active) dot else Color.Transparent, tween(300), label = "Pill")
            Box(
                Modifier.weight(1f + expansion.coerceIn(0f, 1f) * 2.5f)
                    .heightIn(min = 48.dp).clip(CircleShape).background(fill)
                    .border(1.dp, if (active) Color.Transparent else MaterialTheme.colorScheme.outline, CircleShape)
                    .selectable(active, role = Role.RadioButton) { choose(track) }
                    .semantics { contentDescription = track.name },
                contentAlignment = Alignment.Center,
            ) {
                if (active && expansion > 0.65f) {
                    Text(track.name, color = track.foreground(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                } else Box(Modifier.size(12.dp).background(dot, CircleShape))
            }
        }
    }
}

/**
 * Offers explicit local dates for a move or a copy. A week is relative to the original
 * start, even after the user tries several options. The full picker remains available.
 *
 * @param selected Current draft date, used to mark the active chip.
 * @param original Starting day of the source record.
 * @param choose Updates the draft only. Confirmation still goes through the normal save.
 */
@Composable
private fun QuickDates(selected: LocalDate, original: LocalDate, choose: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val options = listOf("Today" to today, "Tomorrow" to today.plusDays(1), "+7 days" to original.plusWeeks(1))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.filter { it.second.year in 1..9999 }.distinctBy { it.second }.forEach { (caption, date) ->
            FilterChip(
                selected = selected == date, onClick = { choose(date) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                ),
                label = { Text(caption) }, modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}
