package com.nyoike.myday.day

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nyoike.myday.day.model.PlanItem
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * Commands shared by the Day and calendar agendas. Each receives the complete identity
 * from its own immutable card. Previews can render with inert actions.
 *
 * @property duplicate Starts an editable, unchecked copy with a different ID.
 * @property reschedule Opens just the date and timing controls for the existing row.
 * @property delete Requests confirmation before removing this exact record.
 */
class PlanActions(
    val duplicate: (PlanItem) -> Unit = {},
    val reschedule: (PlanItem) -> Unit = {},
    val delete: (PlanItem) -> Unit = {},
)

/**
 * Anchors a compact, keyboard-accessible menu to the current row. The menu closes before
 * a command opens a new modal. Scrolling away or replacing the row also drops the popup.
 *
 * @param item Source record, including the start day of an overnight continuation.
 * @param enabled False while this identity is undergoing a database change.
 * @param actions Intent handlers supplied by the Activity's ViewModels.
 */
@Composable
internal fun PlanMenu(item: PlanItem, enabled: Boolean, actions: PlanActions) {
    var expanded by remember(item) { mutableStateOf(false) }
    Box {
        IconButton(
            enabled = enabled, onClick = { expanded = true },
            modifier = Modifier.size(48.dp).semantics {
                contentDescription = "More actions for ${item.title}"
            },
        ) {
            val ink = MaterialTheme.colorScheme.onSurface
            Canvas(Modifier.size(24.dp)) {
                for (i in -1..1) drawCircle(ink, 2.dp.toPx(), center + Offset(0f, i * 7.dp.toPx()))
            }
        }
        DropdownMenu(
            expanded = expanded && enabled, onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(20.dp), containerColor = MaterialTheme.colorScheme.surface,
        ) {
            DropdownMenuItem(text = { Text("Reschedule") }, onClick = {
                expanded = false
                actions.reschedule(item)
            })
            DropdownMenuItem(text = { Text("Duplicate") }, onClick = {
                expanded = false
                actions.duplicate(item)
            })
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = {
                expanded = false
                actions.delete(item)
            })
        }
    }
}

/**
 * Confirms deletion with the item's original date and time. A repeated title or a
 * continuation on the following morning cannot silently select a different row.
 *
 * @param item Frozen snapshot the user requested to remove.
 * @param resolve True only for the explicit Delete button. Back and outside taps cancel.
 */
@Composable
internal fun DeletePlanDialog(item: PlanItem, resolve: (Boolean) -> Unit) {
    val date = item.date.format(DateTimeFormatter.ofPattern("EEE, d MMMM yyyy"))
    val time = item.timeCaption(item.date, timeFormat())
    AlertDialog(
        onDismissRequest = { resolve(false) },
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (item.activity != null) "Delete activity?" else "Delete task?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.title, fontWeight = FontWeight.Bold)
                Text("$date\n$time")
                if (item.activity?.nextDay == true && item.activity.end != java.time.LocalTime.MIDNIGHT) {
                    Text("This removes the activity from both days.")
                }
            }
        },
        confirmButton = { TextButton(onClick = { resolve(true) }) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { resolve(false) }) { Text("Cancel") } },
    )
}

/**
 * Slides one accessible acknowledgement into its own layout space so it never blocks
 * calendar or editor buttons. Consult the system timeout for interactive controls.
 * A paused Activity, modal or pending transaction restarts the timeout on return. The retained text may finish its
 * exit, but only the currently visible command can receive input.
 *
 * @param notice Most recent acknowledgement, or null after dismissal.
 * @param paused True during an editor, confirmation or database command.
 * @param resolve Requests undo for true or dismissal for false, tied to this acknowledgement.
 */
@Composable
internal fun DayNoticeBar(notice: DayNotice?, paused: Boolean, resolve: (DayNotice, Boolean) -> Unit) {
    val accessibility = LocalAccessibilityManager.current
    var last by remember { mutableStateOf<DayNotice?>(null) }
    SideEffect { if (notice != null) last = notice }
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(resolve)
    LaunchedEffect(notice, paused, owner) {
        if (notice == null || paused) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(
                10_000L, containsIcons = true, containsText = true, containsControls = true,
            ) ?: 10_000L)
            latest(notice, false)
        }
    }
    AnimatedVisibility(
        notice != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut(),
    ) {
        val shown = notice ?: last ?: return@AnimatedVisibility
        val enabled = notice != null && !paused
        Surface(color = MaterialTheme.colorScheme.background) {
            Surface(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(24.dp),
                shadowElevation = 3.dp,
            ) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shown.text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                    if (shown.undo != null) TextButton(enabled = enabled, onClick = { resolve(shown, true) }) {
                        Text("Undo", fontWeight = FontWeight.Bold)
                    }
                    IconButton(enabled = enabled, onClick = { resolve(shown, false) },
                        modifier = Modifier.semantics { contentDescription = "Dismiss message" }) {
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        Canvas(Modifier.size(14.dp)) {
                            drawLine(color, Offset.Zero, Offset(size.width, size.height), 2.dp.toPx(), StrokeCap.Round)
                            drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }
}
