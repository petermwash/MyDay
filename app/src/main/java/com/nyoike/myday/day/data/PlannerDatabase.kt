package com.nyoike.myday.day.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One row per plan, including activities that appear on two dates. Times are local minutes
 * since midnight, so crossing a time zone never silently moves a task to another date.
 * A null start represents a task. The Kotlin mapper validates combinations at the boundary.
 *
 * @property id Stable editor UUID. Submitting the same draft again addresses the same row.
 * @property day ISO epoch day on which the plan starts or the task belongs.
 * @property title Required display name, stored once even if two arcs need it.
 * @property notes Optional free text. Empty means no notes.
 * @property startMinute Inclusive activity start from 0 through 1439, null for a task.
 * @property endMinute Exclusive activity end in the same units, null for a task.
 * @property nextDay True when the end belongs to the following date, including exact midnight.
 * @property track Stable category code independent of enum order. Null for tasks.
 * @property dueMinute Optional task deadline, never a duration or an activity boundary.
 * @property done One completion flag shared by every projection of this ID.
 * @property zoneId Original zone of timed entries, null for anytime tasks and unknown legacy zones.
 */
@Entity(tableName = "plans", indices = [Index(value = ["day", "startMinute"])])
internal data class PlanRow(
    @PrimaryKey val id: String,
    val day: Long,
    val title: String,
    val notes: String,
    val startMinute: Int?,
    val endMinute: Int?,
    val nextDay: Boolean,
    val track: String?,
    val dueMinute: Int?,
    val done: Boolean,
    val zoneId: String?,
)

/**
 * The only SQL entry points for Day. Room schedules suspending reads and writes off the
 * main thread and invalidates active windows after the outermost transaction commits.
 */
@Dao
internal interface PlanDao {
    /**
     * Watches [first] through [last] inclusively, plus any positive carry-over into [first].
     * Intervals are bounded to 24 hours, so only yesterday can contribute. A midnight
     * end belongs solely to its starting day. The stable tie-breaker keeps equal slots
     * in the same lanes across launches and updates.
     */
    @Query("""
        SELECT * FROM plans
        WHERE day BETWEEN :first - 1 AND :last
          AND (day >= :first OR (nextDay = 1 AND endMinute > 0))
        ORDER BY day, startMinute, id
    """)
    fun watch(first: Long, last: Long): Flow<List<PlanRow>>

    /** Reads the current version of [id] inside the edit transaction, null for a new draft. */
    @Query("SELECT * FROM plans WHERE id = :id")
    suspend fun find(id: String): PlanRow?

    /** Inserts or updates [row] by primary key without deleting and reinserting an existing row. */
    @Upsert
    suspend fun upsert(row: PlanRow)

    /**
     * Commits the editor's fields in [row] without undoing completion made since it opened.
     * The read and write share one SQLite transaction. Replaying a command after a lost
     * acknowledgement cannot add another row or reset a newer check mark.
     */
    @Transaction
    suspend fun save(row: PlanRow) {
        val current = find(row.id)
        upsert(if (current == null) row else row.copy(
            done = current.done,
            zoneId = if (row.zoneId == null) null else current.zoneId ?: row.zoneId,
        ))
    }

    /**
     * Sets an explicit target instead of inverting a potentially stale read. The caller
     * treats zero affected rows as a missing record and leaves the observed UI intact.
     */
    @Query("UPDATE plans SET done = :done WHERE id = :id")
    suspend fun setDone(id: String, done: Boolean): Int
}

/**
 * Private on-device planner store. Export each version before changing its shape and add
 * a populated upgrade test. An unsupported schema must fail visibly without deleting data.
 */
@Database(entities = [PlanRow::class], version = 2, exportSchema = true)
internal abstract class PlannerDatabase : RoomDatabase() {
    /** Returns Room's generated implementation bound to this connection pool. */
    abstract fun plans(): PlanDao

    /** Production and file-backed tests use the same builder and migration registry. */
    companion object {
        /**
         * Adds the original time-zone field and a compound index whose day prefix covers
         * tasks and activities alike. Version 1 did not record zones. Leaving them null
         * avoids inventing locations or converting any existing wall-clock minutes.
         */
        val migration1To2 = object : Migration(1, 2) {
            /** Extends the populated table in Room's upgrade transaction without rebuilding it. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE plans ADD COLUMN zoneId TEXT")
                db.execSQL("CREATE INDEX index_plans_day_startMinute ON plans(day, startMinute)")
            }
        }

        /**
         * Creates a lazy database using the process [context]. Only tests override [name]
         * so their files can be reopened independently of the user's real planner.
         */
        fun open(context: Context, name: String = "planner.db"): PlannerDatabase =
            Room.databaseBuilder(context.applicationContext, PlannerDatabase::class.java, name)
                .addMigrations(migration1To2)
                .build()
    }
}
