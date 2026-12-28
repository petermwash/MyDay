package com.nyoike.myday.habits.model

import java.time.LocalDate

/**
 * Confirmed streaks as of the real local day, independent of the month being browsed.
 *
 * @property current Consecutive met days ending with the latest closed or confirmed day.
 * @property best Longest such run over all versions, including the current run.
 */
data class Streaks(val current: Int, val best: Int)

/**
 * Detects a missing scheduled date between two consecutive observations. Scan each
 * applicable revision for at most seven dates because weekdays repeat. The interval
 * [start] inclusive to [stop] exclusive can span centuries for a backdated habit.
 * There are no intervening excuses because those are themselves observations.
 */
private fun Habit.hasGap(start: LocalDate, stop: LocalDate): Boolean {
    if (start >= stop) return false
    val index = rules.binarySearchBy(start) { it.from }
    var i = if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    while (i < rules.size && rules[i].from < stop) {
        val rule = rules[i]
        val first = maxOf(start, rule.from)
        val until = minOf(stop, rules.getOrNull(i + 1)?.from ?: stop, first.plusWeeks(1))
        var day = first
        while (day < until) {
            if (rule.due(day)) return true
            day = day.plusDays(1)
        }
        i++
    }
    return false
}

/**
 * Walks recorded days chronologically, breaking runs at a missed goal or any past
 * scheduled gap. Friday followed by Monday is consecutive for a weekday habit.
 * Excuses bridge a gap without adding a success. An unfinished today holds the
 * previous run open, while a reported excess breaks it immediately.
 *
 * @receiver Complete history, including pauses and schedule changes.
 * @param today Real local boundary, never the selected future date.
 * @return Zeroes when there have been no confirmed successes.
 */
fun Habit.streaks(today: LocalDate): Streaks {
    var run = 0
    var best = 0
    var cursor = rules.first().from
    for (date in logs.keys.sorted()) {
        if (date > today) break
        if (run > 0 && hasGap(cursor, date)) run = 0
        when (outcome(date, today)) {
            Outcome.Met -> {
                run++
                best = maxOf(best, run)
            }
            Outcome.Missed, Outcome.Unlogged -> run = 0
            else -> Unit
        }
        cursor = date.plusDays(1)
    }
    if (run > 0 && hasGap(cursor, today)) run = 0
    return Streaks(run, best)
}

/**
 * Counts for the Monday-to-Sunday week containing the selected date.
 *
 * @property met Days with confirmed success.
 * @property eligible Completed scheduled days including unresolved past days.
 * @property unlogged Past days missing a final check-in, also included in [eligible].
 */
data class Consistency(val met: Int, val eligible: Int, val unlogged: Int) {
    /** Whole percentage rounded to nearest, or null when the week has no closed days. */
    val percent: Int? get() = if (eligible == 0) null else (100 * met + eligible / 2) / eligible
}

/**
 * Computes the week containing [selected] using historical rules for each date.
 * Excludes future dates, pauses, off days, excuses and open progress today. Missing
 * past days count toward the denominator but remain visibly distinct from misses.
 */
fun Habit.week(selected: LocalDate, today: LocalDate): Consistency {
    val monday = selected.minusDays(selected.dayOfWeek.value - 1L)
    var met = 0
    var missed = 0
    var missing = 0
    repeat(7) {
        val date = monday.plusDays(it.toLong())
        when (outcome(date, today)) {
            Outcome.Met -> met++
            Outcome.Missed -> missed++
            Outcome.Unlogged -> if (date < today) missing++
            else -> Unit
        }
    }
    return Consistency(met, met + missed + missing, missing)
}
