package com.nyoike.myday.day

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.nyoike.myday.day.model.ActivitySlot
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlannerDraft
import com.nyoike.myday.day.model.Track
import com.nyoike.myday.ui.theme.MyDayTheme
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Fixed debug-only fixture. An overnight-free morning with three tracks, a noon crossing
 * and a task makes the hands, highlight, agenda and calendar directly comparable.
 *
 * @param dark Which side of the theme reveal to inspect.
 * @param surface Stable destination, with no device clock or ViewModel required.
 */
@Composable
private fun DayPreview(dark: Boolean, surface: DaySurface) {
    val time = remember { mutableStateOf(LocalDateTime.of(2028, 2, 29, 10, 9, 34)) }
    val day = time.value.toLocalDate()
    val state = DayUiState(
        surface = surface, selectedId = "design",
        items = listOf(
            PlanItem("walk", day, "Walk", activity = ActivitySlot(
                LocalTime.of(6, 0), LocalTime.of(7, 30), false, Track.Rest)),
            PlanItem("design", day, "Design", "Sketch the morning layout", ActivitySlot(
                LocalTime.of(8, 0), LocalTime.of(10, 0), false, Track.Focus)),
            PlanItem("meeting", day, "Review", activity = ActivitySlot(
                LocalTime.of(10, 30), LocalTime.of(12, 15), false, Track.Collaboration)),
            PlanItem("list", day, "Make a shopping list"),
        ),
    )
    MyDayTheme(dark) {
        DayScreen(state, dark, time, {}, {}, {}, {}, {}, { _, _, _ -> }, { _, _ -> }, {})
    }
}

/** Checks readable category labels and a selected interval against warm paper. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun LightClockPreview() = DayPreview(false, DaySurface.Clock)

/** Checks contrast and long titles on a compact charcoal dial. */
@Preview(widthDp = 320, heightDp = 700)
@Composable
private fun DarkClockPreview() = DayPreview(true, DaySurface.Clock)

/** Exposes the tablet split between the inset dial and its selected agenda row. */
@Preview(widthDp = 900, heightDp = 720)
@Composable
private fun DetailsPreview() = DayPreview(false, DaySurface.Details)

/** Verifies the centred leap-day carousel and a populated agenda at rest. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun CalendarPreview() = DayPreview(true, DaySurface.Calendar)

/** Displays the four fully entered groups without relying on a platform dialog window. */
@Preview(widthDp = 390, heightDp = 800)
@Preview(widthDp = 320, heightDp = 840, fontScale = 2f)
@Composable
private fun ActivityEditorPreview() {
    val draft = PlannerDraft("preview", java.time.LocalDate.of(2028, 2, 29), title = "Morning walk",
        track = Track.Rest)
    MyDayTheme(false) {
        EditorSheet(EditorState(draft), emptyList(), false, remember { List(4) { Animatable(1f) } }, {}, {}, {})
    }
}

/** Shows an optional deadline and the dark task variant without any activity controls. */
@Preview(widthDp = 390, heightDp = 680)
@Composable
private fun TaskEditorPreview() {
    val draft = PlannerDraft("preview", java.time.LocalDate.of(2028, 2, 29), title = "Call Mum",
        timed = false, hasDue = true)
    MyDayTheme(true) {
        EditorSheet(EditorState(draft), emptyList(), true, remember { List(4) { Animatable(1f) } }, {}, {}, {})
    }
}
