package com.nyoike.myday.habits

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.nyoike.myday.habits.model.*
import com.nyoike.myday.ui.theme.MyDayTheme
import java.time.LocalDate

/**
 * Fixed leap-day examples for the preview renderer. No production repository, time
 * listener or launcher is constructed. [history] opens a single month's detail.
 */
@Composable
private fun HabitPreview(dark: Boolean, history: Boolean) {
    val today = LocalDate.of(2028, 2, 29)
    val rule = HabitRule(today.minusDays(8), "Read", target = 10, unit = "pages")
    val build = Habit("read", listOf(rule), (0L..8L).associate {
        today.minusDays(it) to CheckIn(if (it == 0L) 4 else 10)
    })
    val limit = Habit("limit", listOf(HabitRule(today, "Sugary drinks", Goal.Break, 0)), emptyMap())
    val habits = listOf(build, limit)
    val state = HabitsState(today, habits, habits.associate { it.id to it.streaks(today) },
        open = true, detail = if (history) build.id else null)
    MyDayTheme(dark) {
        HabitsScreen(state, today, dark, HabitActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, {}), {}, {}, {})
    }
}

/** Checks both goal directions against the light clock palette on a phone. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun LightHabitsPreview() = HabitPreview(dark = false, history = false)

/** Shows the dark calendar and an open day's effect on a confirmed run. */
@Preview(widthDp = 390, heightDp = 900)
@Composable
private fun DarkHistoryPreview() = HabitPreview(dark = true, history = true)
