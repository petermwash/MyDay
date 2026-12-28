package com.nyoike.myday.habits.data

import com.nyoike.myday.habits.model.*
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Converts civil dates at the storage boundary. No device offsets enter primary keys.
 * @property dao Generated transaction implementation from the same database used by Day.
 */
internal class RoomHabitRepository(private val dao: HabitDao) : HabitRepository {
    /** Sorts versions and builds a date index off the UI thread for each committed snapshot. */
    override fun observe(): Flow<List<Habit>> = dao.watch().map { rows ->
        rows.map { history ->
            Habit(history.parent.id, history.rules.sortedBy { it.firstDay }.map { it.toRule() },
                history.logs.associate { LocalDate.ofEpochDay(it.day) to CheckIn(it.amount, it.confirmed, it.excused) })
        }
    }.flowOn(Dispatchers.Default)

    /** Encodes both sides of the edit so the DAO can compare the original before applying it. */
    override suspend fun revise(id: String, before: HabitRule?, after: HabitRule) {
        require(id.isNotBlank())
        dao.revise(before?.row(id), after.row(id))
    }

    /** Validates eligibility before asking SQLite to verify the same schedule still applies. */
    override suspend fun record(
        id: String, date: LocalDate, today: LocalDate, rule: HabitRule, before: CheckIn?, after: CheckIn?,
    ) {
        require(date <= today && rule.due(date))
        require(after?.confirmed != true || (rule.goal == Goal.Break && requireNotNull(after.count) <= rule.target))
        val day = date.toEpochDay()
        dao.record(rule.row(id), day, before?.row(id, day), after?.row(id, day))
    }
}

/** Maps a complete revision for [id] to stable text codes and a Monday-first bit mask. */
private fun HabitRule.row(id: String) = RuleRow(
    id, from.toEpochDay(), name, goal == Goal.Break, target, unit,
    weekdays.sumOf { 1 shl (it.value - 1) }, end?.toEpochDay(),
    when (mode) {
        HabitMode.Active -> "active"
        HabitMode.Paused -> "paused"
        HabitMode.Archived -> "archived"
    },
)

/** Decodes stored weekdays and validates the resulting definition. Unknown modes fail visibly. */
private fun RuleRow.toRule() = HabitRule(
    LocalDate.ofEpochDay(firstDay), name, if (isLimit) Goal.Break else Goal.Build, target, unit,
    DayOfWeek.entries.filterTo(mutableSetOf()) { days and (1 shl (it.value - 1)) != 0 },
    lastDay?.let(LocalDate::ofEpochDay),
    when (mode) {
        "active" -> HabitMode.Active
        "paused" -> HabitMode.Paused
        "archived" -> HabitMode.Archived
        else -> error("Unknown schedule state")
    },
)

/** Attaches the stable parent and epoch [day] to a replaceable observation. */
private fun CheckIn.row(id: String, day: Long) = LogRow(id, day, count, confirmed, excused)
