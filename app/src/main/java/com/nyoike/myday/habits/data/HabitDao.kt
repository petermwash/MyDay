package com.nyoike.myday.habits.data

import androidx.room.*
import com.nyoike.myday.habits.model.HabitConflict
import kotlinx.coroutines.flow.Flow

/**
 * Stable parent for versioned definitions and check-ins. Archive keeps this row intact.
 * @property id Random identifier allocated once when the user starts a new draft.
 */
@Entity(tableName = "habits")
internal data class HabitRow(@PrimaryKey val id: String)

/**
 * A full schedule version. The composite primary key indexes lookup by habit and day.
 *
 * @property habitId Owning parent, shared with observations.
 * @property firstDay Inclusive effective epoch day. Greatest applicable key wins.
 * @property name Title at the time the revision took effect.
 * @property isLimit True for a break goal. Avoids relying on a Kotlin enum ordinal.
 * @property target Minimum or maximum number of whole units.
 * @property unit Optional caption, stored as empty text when omitted.
 * @property days Seven-bit ISO mask, with Monday in the least significant bit.
 * @property lastDay Optional inclusive final epoch day.
 * @property mode Stable active, paused or archived storage code.
 */
@Entity(
    tableName = "habit_rules", primaryKeys = ["habitId", "firstDay"],
    foreignKeys = [ForeignKey(entity = HabitRow::class, parentColumns = ["id"], childColumns = ["habitId"])],
)
internal data class RuleRow(
    val habitId: String, val firstDay: Long, val name: String, val isLimit: Boolean,
    val target: Int, val unit: String, val days: Int, val lastDay: Long?, val mode: String,
)

/**
 * At most one daily check-in per parent, including days later corrected or excused.
 * @property habitId Foreign key to the stable identity.
 * @property day Calendar date as an epoch day, independent of time-zone offset changes.
 * @property amount Nullable only for an excuse without prior progress.
 * @property confirmed User explicitly confirmed a limit goal on this date.
 * @property excused Preserve underlying progress but skip the day in calculations.
 */
@Entity(
    tableName = "habit_logs", primaryKeys = ["habitId", "day"],
    foreignKeys = [ForeignKey(entity = HabitRow::class, parentColumns = ["id"], childColumns = ["habitId"])],
)
internal data class LogRow(
    val habitId: String, val day: Long, val amount: Int?, val confirmed: Boolean, val excused: Boolean,
)

/**
 * Room loads both child collections in the transaction that selects the parents.
 * @property parent Stable identity even for habits sharing a name.
 * @property rules All versions, sorted by the repository before evaluating dates.
 * @property logs Sparse daily results. A missing child means no check-in.
 */
internal data class HistoryRow(
    @Embedded val parent: HabitRow,
    @Relation(parentColumn = "id", entityColumn = "habitId") val rules: List<RuleRow>,
    @Relation(parentColumn = "id", entityColumn = "habitId") val logs: List<LogRow>,
)

/** SQLite operations for the offline tracker. Only habit tables invalidate the observation. */
@Dao
internal interface HabitDao {
    /** Delivers complete, consistent snapshots even when a revision and a check-in race. */
    @Transaction
    @Query("SELECT * FROM habits ORDER BY rowid")
    fun watch(): Flow<List<HistoryRow>>

    /** Inserts a previously unseen identity before any of its dependent rows. */
    @Insert
    suspend fun create(row: HabitRow)

    /** Appends a revision or replaces the same still-unlogged effective day. */
    @Upsert
    suspend fun saveRule(row: RuleRow)

    /** Finds the most recent version effective on or before [day] using the primary key. */
    @Query("SELECT * FROM habit_rules WHERE habitId = :id AND firstDay <= :day ORDER BY firstDay DESC LIMIT 1")
    suspend fun rule(id: String, day: Long): RuleRow?

    /** Finds the last recorded date so even concurrent check-ins keep their original target. */
    @Query("SELECT MAX(day) FROM habit_logs WHERE habitId = :id")
    suspend fun lastLog(id: String): Long?

    /** Selects the one observation used for a conditional correction or deletion. */
    @Query("SELECT * FROM habit_logs WHERE habitId = :id AND day = :day")
    suspend fun log(id: String, day: Long): LogRow?

    /** Writes a replacement total without incrementing it again on a repeated submission. */
    @Upsert
    suspend fun saveLog(row: LogRow)

    /** Returns a single check-in to unknown. Neither the schedule nor other dates are removed. */
    @Query("DELETE FROM habit_logs WHERE habitId = :id AND day = :day")
    suspend fun clear(id: String, day: Long)

    /**
     * Adds a definition and its parent atomically. Only the latest, unlogged portion of
     * a schedule may change. A stale editor cannot overwrite an intervening observation.
     */
    @Transaction
    suspend fun revise(before: RuleRow?, after: RuleRow) {
        val current = rule(after.habitId, Long.MAX_VALUE)
        if (current == after) return
        if (current != before || (current != null && after.firstDay < current.firstDay) ||
            (lastLog(after.habitId) ?: Long.MIN_VALUE) >= after.firstDay) throw HabitConflict()
        if (current == null) create(HabitRow(after.habitId))
        saveRule(after)
    }

    /**
     * Rejects stale schedule or value changes in the same transaction as the write.
     * Replaying the same correction or clear is safe even after an interrupted response.
     */
    @Transaction
    suspend fun record(expected: RuleRow, day: Long, before: LogRow?, after: LogRow?) {
        val id = expected.habitId
        if (rule(id, day) != expected) throw HabitConflict()
        val current = log(id, day)
        if (current == after) return
        if (current != before) throw HabitConflict()
        if (after == null) clear(id, day) else saveLog(after)
    }
}
