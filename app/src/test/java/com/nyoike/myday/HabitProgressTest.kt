package com.nyoike.myday

import com.nyoike.myday.habits.model.*
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Calendar examples for the same pure projections used by the clock, cards and history. */
class HabitProgressTest {
    /** Friday before a weekend and a new calendar year. Monday is January 1. */
    private val friday = LocalDate.of(2023, 12, 29)

    /** Weekday minimum with no weekend obligations. */
    private val walk = HabitRule(friday, "Walk", target = 20, unit = "minutes",
        weekdays = DayOfWeek.entries.take(5).toSet())

    /** Creates one history without relying on insertion order or the device wall clock. */
    private fun history(vararg entries: Pair<LocalDate, CheckIn>) =
        Habit("walk", listOf(walk), entries.toMap())

    /** Friday and Monday are consecutive. Partial Tuesday is neutral until midnight. */
    @Test
    fun weekdayRunsCrossYearAndUnfinishedTodayIsNeutral() {
        val monday = friday.plusDays(3)
        val tuesday = monday.plusDays(1)
        val habit = history(tuesday to CheckIn(3), monday to CheckIn(20), friday to CheckIn(30))
        assertEquals(Outcome.Off, habit.outcome(friday.plusDays(1), tuesday))
        assertEquals(Outcome.Progress, habit.outcome(tuesday, tuesday))
        assertEquals(Streaks(2, 2), habit.streaks(tuesday))
        assertEquals(Consistency(1, 1, 0), habit.week(monday, tuesday))
        assertEquals(Outcome.Missed, habit.outcome(tuesday, tuesday.plusDays(1)))
        assertEquals(Streaks(0, 2), habit.streaks(tuesday.plusDays(1)))
        assertEquals(50, habit.week(tuesday, tuesday.plusDays(1)).percent)
    }

    /** A missing past observation remains unknown. Backfilling repairs the run and denominator. */
    @Test
    fun correctionRejoinsRunsAndClearBreaksThemAgain() {
        val monday = friday.plusDays(3)
        val tuesday = monday.plusDays(1)
        val habit = history(friday to CheckIn(20), tuesday to CheckIn(20))
        assertEquals(Outcome.Unlogged, habit.outcome(monday, tuesday))
        assertEquals(Streaks(1, 1), habit.streaks(tuesday))
        assertEquals(Consistency(1, 2, 1), habit.week(monday, tuesday))
        val fixed = habit.copy(logs = habit.logs + (monday to CheckIn(20)))
        assertEquals(Streaks(3, 3), fixed.streaks(tuesday))
        assertEquals(100, fixed.week(monday, tuesday).percent)
        assertEquals(Streaks(0, 1), history(friday to CheckIn(20)).streaks(tuesday))
    }

    /** A zero is a count, not a confirmation. A slip after confirmation immediately revises success. */
    @Test
    fun limitRequiresExplicitEvidenceEvenForZero() {
        val rule = walk.copy(goal = Goal.Break, target = 0)
        val habit = Habit("soda", listOf(rule), emptyMap())
        assertEquals(Outcome.Unlogged, habit.outcome(friday, friday))
        assertNull(habit.week(friday, friday).percent)
        assertEquals(Outcome.Progress, rule.outcome(friday, friday, CheckIn(0)))
        val yes = habit.onDate(friday, friday).complete()
        assertEquals(CheckIn(0, confirmed = true), yes)
        assertEquals(Outcome.Met, rule.outcome(friday, friday, yes))
        assertEquals(Outcome.Missed, rule.outcome(friday, friday, CheckIn(1)))
        val reduce = rule.copy(target = 2)
        assertEquals(Outcome.Met, reduce.outcome(friday, friday, CheckIn(2, true)))
        assertEquals(Outcome.Progress, reduce.outcome(friday, friday, CheckIn(2)))
        assertEquals(Outcome.Unlogged, reduce.outcome(friday, friday.plusDays(1), CheckIn(2)))
        assertEquals(Outcome.Missed, reduce.outcome(friday, friday, CheckIn(3)))
    }

    /** Pause, a new target, an excuse and a weekday change cross February 29 without rewriting history. */
    @Test
    fun leapDayPauseScheduleChangeAndArchiveRetainEarlierResults() {
        val leap = LocalDate.of(2024, 2, 29)
        val first = walk.copy(from = leap.minusDays(2))
        val pause = first.copy(from = leap.minusDays(1), mode = HabitMode.Paused)
        val resume = first.copy(from = leap, target = 30, weekdays = setOf(DayOfWeek.THURSDAY, DayOfWeek.SATURDAY))
        val archive = resume.copy(from = leap.plusDays(3), mode = HabitMode.Archived)
        val saturday = leap.plusDays(2)
        val habit = Habit("walk", listOf(first, pause, resume, archive), mapOf(
            first.from to CheckIn(20), leap to CheckIn(10, excused = true), saturday to CheckIn(30)))
        val today = leap.plusWeeks(2)
        assertEquals(Outcome.Met, habit.outcome(first.from, today))
        assertEquals(Outcome.Off, habit.outcome(pause.from, today))
        assertEquals(Outcome.Excused, habit.outcome(leap, today))
        assertEquals(CheckIn(10), habit.logs[leap]!!.unexcused())
        assertEquals(Outcome.Off, habit.outcome(leap.plusDays(1), today))
        assertEquals(Outcome.Off, habit.outcome(leap.plusWeeks(1), today))
        assertEquals(Streaks(2, 2), habit.streaks(today))
        assertEquals(Consistency(2, 2, 0), habit.week(leap, today))
        assertEquals(Outcome.Missed, resume.outcome(leap, today, CheckIn(20)))
    }

    /** An inclusive finish and future guard prevent phantom successes when browsing other months. */
    @Test
    fun noFutureCreditOrObligationAfterFinish() {
        val monday = friday.plusDays(3)
        val habit = Habit("walk", listOf(walk.copy(end = monday)),
            mapOf(friday to CheckIn(20), monday to CheckIn(40)))
        assertEquals(Outcome.Upcoming, habit.outcome(monday, friday))
        assertFalse(habit.onDate(monday, friday).writable)
        assertEquals(Streaks(1, 1), habit.streaks(friday))
        assertNull(habit.week(monday, friday).percent)
        assertEquals(Outcome.Met, habit.outcome(monday, monday))
        assertEquals(Outcome.Off, habit.outcome(monday.plusDays(1), monday.plusDays(1)))
        assertEquals(Streaks(2, 2), habit.streaks(LocalDate.of(9999, 12, 31)))
    }

    /** Large gaps across revisions still detect even one unobserved scheduled day in between. */
    @Test
    fun longPausedIntervalsAndSingleMissingDay() {
        val end = LocalDate.of(9999, 12, 31)
        val start = LocalDate.of(1, 1, 1)
        val daily = HabitRule(start, "Read")
        val paused = daily.copy(from = start.plusDays(1), mode = HabitMode.Paused)
        val habit = Habit("book", listOf(daily, paused, daily.copy(from = end)),
            mapOf(start to CheckIn(1), end to CheckIn(1)))
        assertEquals(Streaks(2, 2), habit.streaks(end))
        val changed = habit.copy(rules = listOf(daily, paused, daily.copy(from = end.minusDays(1))))
        assertEquals(Streaks(1, 1), changed.streaks(end))
    }

    /** Reject impossible targets and date intervals but allow a zero maximum for a break goal. */
    @Test
    fun draftValidationProtectsScheduleAndCountInvariants() {
        val draft = HabitDraft("id", friday, name = "Walk")
        assertNotNull(draft.copy(weekdays = emptySet()).error(null))
        assertNotNull(draft.copy(end = friday, weekdays = setOf(DayOfWeek.MONDAY)).error(null))
        assertNotNull(draft.copy(target = "0").error(null))
        assertNull(draft.copy(target = "0", goal = Goal.Break).error(null))
        assertNotNull(draft.error(friday.plusDays(1)))
        assertNotNull(draft.copy(end = friday.minusDays(1)).error(null))
        assertNull(draft.copy(end = friday).error(friday))
    }
}
