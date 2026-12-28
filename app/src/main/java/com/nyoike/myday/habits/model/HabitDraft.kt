package com.nyoike.myday.habits.model

import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Bounded, partially editable schedule fields. Text input may temporarily be blank.
 * @property id Stable submission identity, retained even after a failed write.
 * @property from Inclusive start for creation or the new revision.
 * @property name Descriptive title trimmed only on commit.
 * @property goal Build a minimum or break a habit with a limit.
 * @property target Whole-number input retained as text while the user types.
 * @property unit Optional short count label.
 * @property weekdays Current ISO weekday choices, possibly empty during editing.
 * @property end Optional inclusive finish date.
 * @property mode Whether this revision tracks, pauses or archives the habit.
 */
data class HabitDraft(
    val id: String, val from: LocalDate, val name: String = "", val goal: Goal = Goal.Build,
    val target: String = "1", val unit: String = "", val weekdays: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val end: LocalDate? = null, val mode: HabitMode = HabitMode.Active,
) : Serializable {
    /**
     * Reports the first actionable validation error. New habits may be backdated.
     * For a revision [earliest] guards every historical observation, even an excuse.
     */
    fun error(earliest: LocalDate?): String? = when {
        name.isBlank() -> "Give this habit a name."
        target.toIntOrNull() == null || target.toInt() !in 0..999_999 -> "Enter a whole number up to 999,999."
        goal == Goal.Build && target.toInt() == 0 -> "A build goal needs a target of at least one."
        weekdays.isEmpty() -> "Choose at least one weekday."
        from.year !in 1..9999 || (earliest != null && from < earliest) -> "Choose a date on or after $earliest."
        end != null && end < from -> "Choose an end on or after the start."
        mode == HabitMode.Active && end != null &&
            (0L..6L).none { from.plusDays(it) <= end && from.plusDays(it).dayOfWeek in weekdays } ->
            "No selected weekdays fall in this date range."
        else -> null
    }

    /** Converts validated fields to the complete snapshot needed for future historical reads. */
    fun rule() = HabitRule(from, name.trim(), goal, target.toInt(), unit.trim(), weekdays, end, mode)
}

/**
 * One card's immutable command context. Keeping the expected log and version with
 * the date prevents delayed taps from applying an old count to a newly selected day.
 *
 * @property id Stable parent identity.
 * @property date Selected date on either screen.
 * @property rule Historical definition, falling back to the initial rule before creation.
 * @property log Current observation, null until the first explicit action.
 * @property outcome Evaluated using the same local day as streak statistics.
 */
data class HabitDay(
    val id: String, val date: LocalDate, val rule: HabitRule, val log: CheckIn?, val outcome: Outcome,
) : Serializable {
    /** Count displayed as the starting point for a new entry, never evidence by itself. */
    val count: Int get() = log?.count ?: 0

    /** Includes explicitly excused dates so they can be restored directly from Day. */
    val due: Boolean get() = outcome != Outcome.Off

    /** A future scheduled date is visible but read-only until that local day starts. */
    val writable: Boolean get() = due && outcome != Outcome.Upcoming

    /** Confirms the current limit total or records the minimum reached for a build goal. */
    fun complete(): CheckIn = if (rule.goal == Goal.Break) CheckIn(count, confirmed = true)
        else CheckIn(maxOf(count, rule.target))

    /** Keeps any count and confirmation beneath an excuse so reversing it is lossless. */
    fun excuse(): CheckIn = log?.copy(excused = true) ?: CheckIn(null, excused = true)
}

/** Binds the exact historical schedule to [date] before exposing editable actions to either view. */
fun Habit.onDate(date: LocalDate, today: LocalDate): HabitDay =
    HabitDay(id, date, ruleAt(date) ?: rules.first(), logs[date], outcome(date, today))
