package com.nyoike.myday.habits.model

import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Daily direction. The persisted goal is a whole number of the user's chosen unit. */
enum class Goal {
    /** Reach at least the target. A target of one also serves as a simple checkbox. */
    Build,

    /** Stay at or below the limit and explicitly confirm the day, even when the limit is zero. */
    Break,
}

/** A revision can interrupt the schedule without removing earlier results. */
enum class HabitMode {
    /** Only the configured weekdays in the inclusive date range are due. */
    Active,

    /** Temporarily skip all days until a new active revision starts. */
    Paused,

    /** Retain history in the archive, with the option to restore the same identity. */
    Archived,
}

/**
 * All conditions used to interpret a check-in at a particular point in history.
 * A newer revision supersedes this one starting on its own first day. Serializable so
 * a draft can keep its small optimistic concurrency baseline across recreation.
 *
 * @property from Inclusive first civil day in the device calendar.
 * @property name Human-readable title, independent of the stable habit ID.
 * @property goal Whether the number is a minimum or a maximum.
 * @property target Whole units from zero to 999,999. Build requires at least one.
 * @property unit Short label such as minutes. Empty uses a simple count.
 * @property weekdays Nonempty ISO weekdays. Weekends need no special case.
 * @property end Optional inclusive last day. An absent end means no planned finish.
 * @property mode Active, temporarily paused or archived from [from].
 */
data class HabitRule(
    val from: LocalDate,
    val name: String,
    val goal: Goal = Goal.Build,
    val target: Int = 1,
    val unit: String = "",
    val weekdays: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val end: LocalDate? = null,
    val mode: HabitMode = HabitMode.Active,
) : Serializable {
    init {
        require(name.isNotBlank() && name.length <= 100 && unit.length <= 24)
        require(weekdays.isNotEmpty() && target in (if (goal == Goal.Build) 1 else 0)..999_999)
        require(from.year in 1..9999 && (end == null || (end.year in 1..9999 && end >= from)))
    }

    /** Tests [date] against this one revision. The caller first resolves the applicable version. */
    fun due(date: LocalDate): Boolean = mode == HabitMode.Active && date >= from &&
        (end == null || date <= end) && date.dayOfWeek in weekdays
}

/**
 * A single, replaceable daily observation. Absence of the entire record means unknown.
 *
 * @property count Total units reported. Null is allowed only for an excuse without prior progress.
 * @property confirmed Explicit end-of-day confirmation for a limit. A new count clears it.
 * @property excused Excludes the day from streaks and rates while retaining any underlying count.
 */
data class CheckIn(val count: Int?, val confirmed: Boolean = false, val excused: Boolean = false) : Serializable {
    init {
        require(if (count == null) excused && !confirmed else count in 0..999_999)
    }

    /** Removes an excuse and recovers the previous log, or returns to unlogged when none existed. */
    fun unexcused(): CheckIn? = count?.let { copy(excused = false) }
}

/** Calendar states preserve the difference between missing evidence and a reported miss. */
enum class Outcome {
    /** Outside the scheduled interval, on an off weekday, paused or archived. */
    Off,
    /** Due later. Future dates cannot receive a check-in. */
    Upcoming,
    /** Scheduled but no observation exists, including a silent zero-limit day. */
    Unlogged,
    /** An unfinished count or an unconfirmed limit on the current day. */
    Progress,
    /** A reached minimum or a confirmed total within the limit. */
    Met,
    /** A broken limit or a closed day with incomplete recorded progress. */
    Missed,
    /** Intentionally excluded from the schedule's performance statistics. */
    Excused,
}

/**
 * Interprets the observation for [date] relative to [today]. An excess takes priority
 * over confirmation. A partial build is open until midnight. An unconfirmed limit
 * below the maximum remains unknown after midnight, even if occurrences were counted.
 */
fun HabitRule.outcome(date: LocalDate, today: LocalDate, log: CheckIn?): Outcome = when {
    !due(date) -> Outcome.Off
    date > today -> Outcome.Upcoming
    log == null -> Outcome.Unlogged
    log.excused -> Outcome.Excused
    goal == Goal.Build && requireNotNull(log.count) >= target -> Outcome.Met
    goal == Goal.Break && requireNotNull(log.count) > target -> Outcome.Missed
    goal == Goal.Break && log.confirmed -> Outcome.Met
    date == today -> Outcome.Progress
    goal == Goal.Break -> Outcome.Unlogged
    else -> Outcome.Missed
}

/**
 * One consistent snapshot read in a Room transaction. Only actual observations occupy space.
 *
 * @property id Stable identity shared across all dates and both destinations.
 * @property rules Nonempty revisions in strictly ascending effective-date order.
 * @property logs Observations keyed by local civil date, including explicitly excused days.
 */
data class Habit(val id: String, val rules: List<HabitRule>, val logs: Map<LocalDate, CheckIn>) {
    init {
        require(id.isNotBlank() && rules.isNotEmpty() && rules.zipWithNext().all { (a, b) -> a.from < b.from })
    }

    /** Finds the last effective rule via binary search. Before creation there is no rule. */
    fun ruleAt(date: LocalDate): HabitRule? {
        val index = rules.binarySearchBy(date) { it.from }
        return rules.getOrNull(if (index >= 0) index else -index - 2)
    }

    /** Resolves historical goals before evaluating the date, keeping old results stable after edits. */
    fun outcome(date: LocalDate, today: LocalDate): Outcome =
        ruleAt(date)?.outcome(date, today, logs[date]) ?: Outcome.Off

    /**
     * Changes start no earlier than today, the latest revision and the first unlogged
     * day after the newest observation. A logged day keeps its original units and goal.
     */
    fun earliestEdit(today: LocalDate): LocalDate =
        maxOf(today, rules.last().from, logs.keys.maxOrNull()?.plusDays(1) ?: today)
}

/** Raised when a competing check-in or revision would be lost by replaying a stale form. */
class HabitConflict : IllegalStateException()

/** The single write boundary for both Day and Habits. All mutations use absolute values. */
interface HabitRepository {
    /** Observes rules and daily observations atomically, including archived histories. */
    fun observe(): Flow<List<Habit>>

    /**
     * Creates [id] when [before] is null or revises its latest definition. Replaying [after]
     * is harmless. A conflicting revision or a log in the affected range throws [HabitConflict].
     */
    suspend fun revise(id: String, before: HabitRule?, after: HabitRule)

    /**
     * Checks the effective [rule] and [before] under the same lock as writing [after] for [date].
     * Null clears the check-in. Rejects off days and dates later than [today].
     */
    suspend fun record(id: String, date: LocalDate, today: LocalDate, rule: HabitRule, before: CheckIn?, after: CheckIn?)
}
