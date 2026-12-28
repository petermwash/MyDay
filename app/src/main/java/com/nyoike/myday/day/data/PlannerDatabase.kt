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
import com.nyoike.myday.day.model.PlanConflict
import com.nyoike.myday.habits.data.*
import com.nyoike.myday.business.data.*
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
 * @property startOffset UTC offset seconds chosen for a repeated start or deadline, otherwise null.
 * @property endOffset UTC offset seconds chosen separately for a repeated end, otherwise null.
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
    val startOffset: Int?,
    val endOffset: Int?,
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

    /** Removes one row by [id] only after its full expected value has been checked. */
    @Query("DELETE FROM plans WHERE id = :id")
    suspend fun remove(id: String): Int

    /**
     * Compares [before] with the current row under a write transaction, then applies
     * [after]. A null target deletes and a null original inserts. Replaying a committed
     * operation is harmless. A different current value signals a stale editor or undo.
     */
    @Transaction
    suspend fun commit(before: PlanRow?, after: PlanRow?) {
        val id = (before ?: requireNotNull(after)).id
        val current = find(id)
        if (current == after) return
        if (current != before) throw PlanConflict()
        if (after == null) check(remove(id) == 1) else upsert(after)
    }
}

/**
 * Private on-device planner store. Export each version before changing its shape and add
 * a populated upgrade test. An unsupported schema must fail visibly without deleting data.
 */
@Database(
    entities = [PlanRow::class, HabitRow::class, RuleRow::class, LogRow::class, BusinessRow::class, EventRow::class, MonthRow::class, CostRow::class],
    version = 7, exportSchema = true,
)
internal abstract class PlannerDatabase : RoomDatabase() {
    /** Returns Room's generated implementation bound to this connection pool. */
    abstract fun plans(): PlanDao

    /** Shares the existing local file while keeping the two observation paths independent. */
    abstract fun habits(): HabitDao

    /** Exposes the ledger tables separately from planner and habit observations. */
    abstract fun business(): BusinessDao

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
         * Adds nullable occurrence selections. Existing rows never had an explicit
         * choice, so the migration preserves that uncertainty without shifting times.
         */
        val migration2To3 = object : Migration(2, 3) {
            /** Adds both fields in place, retaining the date index and every stable identity. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE plans ADD COLUMN startOffset INTEGER")
                db.execSQL("ALTER TABLE plans ADD COLUMN endOffset INTEGER")
            }
        }

        /** Adds empty habit tables without rewriting any plan or seeding example data. */
        val migration3To4 = object : Migration(3, 4) {
            /** Composite keys cover both foreign-key lookup and the one-result-per-day invariant. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE habits (id TEXT NOT NULL PRIMARY KEY)")
                db.execSQL("""
                    CREATE TABLE habit_rules (
                        habitId TEXT NOT NULL, firstDay INTEGER NOT NULL, name TEXT NOT NULL,
                        isLimit INTEGER NOT NULL, target INTEGER NOT NULL, unit TEXT NOT NULL,
                        days INTEGER NOT NULL, lastDay INTEGER, mode TEXT NOT NULL,
                        PRIMARY KEY(habitId, firstDay), FOREIGN KEY(habitId) REFERENCES habits(id)
                    )
                """)
                db.execSQL("""
                    CREATE TABLE habit_logs (
                        habitId TEXT NOT NULL, day INTEGER NOT NULL, amount INTEGER,
                        confirmed INTEGER NOT NULL, excused INTEGER NOT NULL,
                        PRIMARY KEY(habitId, day), FOREIGN KEY(habitId) REFERENCES habits(id)
                    )
                """)
            }
        }

        /** Adds an empty ledger without rewriting or seeding any existing personal data. */
        val migration4To5 = object : Migration(4, 5) {
            /** Keep insertion order unique and protect the links used for settlements and refunds. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE business (
                        id TEXT NOT NULL PRIMARY KEY, currency TEXT NOT NULL,
                        zone TEXT NOT NULL, stock INTEGER NOT NULL
                    )
                """)
                db.execSQL("""
                    CREATE TABLE ledger (
                        id TEXT NOT NULL PRIMARY KEY, book TEXT NOT NULL, sequence INTEGER NOT NULL,
                        day INTEGER NOT NULL, kind TEXT NOT NULL, amount INTEGER NOT NULL,
                        note TEXT NOT NULL, category TEXT NOT NULL, cash INTEGER, party TEXT NOT NULL,
                        due INTEGER, cost INTEGER NOT NULL, source TEXT, coversFrom INTEGER, coversTo INTEGER,
                        FOREIGN KEY(book) REFERENCES business(id), FOREIGN KEY(source) REFERENCES ledger(id)
                    )
                """)
                db.execSQL("CREATE UNIQUE INDEX index_ledger_book_sequence ON ledger(book, sequence)")
                db.execSQL("CREATE INDEX index_ledger_source ON ledger(source)")
                db.execSQL("CREATE INDEX index_ledger_day ON ledger(day)")
            }
        }

        /** Adds durable monthly reports beside the unmodified version-five journal. */
        val migration5To6 = object : Migration(5, 6) {
            /** The composite key admits exactly one report per business and ISO calendar month. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE business_months (
                        book TEXT NOT NULL, period TEXT NOT NULL, revision INTEGER NOT NULL,
                        closed INTEGER NOT NULL, snapshot BLOB NOT NULL,
                        PRIMARY KEY(book, period), FOREIGN KEY(book) REFERENCES business(id)
                    )
                """)
            }
        }

        /** Preserve the existing single business as the selection and introduce per-business recurring terms. */
        val migration6To7 = object : Migration(6, 7) {
            /** Defaults on both profile columns match fresh installs. No ledger or monthly rows are rewritten. */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE business ADD COLUMN name TEXT NOT NULL DEFAULT 'My business'")
                db.execSQL("ALTER TABLE business ADD COLUMN selected INTEGER NOT NULL DEFAULT 1")
                db.execSQL("""
                    CREATE TABLE cost_plans (
                        book TEXT NOT NULL, id TEXT NOT NULL, label TEXT NOT NULL, first TEXT NOT NULL,
                        amount INTEGER NOT NULL, rate INTEGER NOT NULL, term INTEGER NOT NULL,
                        payment INTEGER NOT NULL, stop TEXT, PRIMARY KEY(book, id),
                        FOREIGN KEY(book) REFERENCES business(id)
                    )
                """)
            }
        }

        /**
         * Request a durable commit for every acknowledged planner, habit and business change.
         * A device losing power can discard a recent WAL commit under NORMAL synchronization.
         * FULL adds a storage flush on the writer. Room runs those writes off the UI thread.
         * Keep a payment's two legs and each batch of monthly bills in one transaction so they
         * share a single flush. This connection setting must be reapplied on every open.
         */
        private val durableWrites = object : RoomDatabase.Callback() {
            /** Configure the writer after migration and before user transactions can begin. */
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA synchronous = FULL")
            }
        }

        /**
         * Creates a lazy database using the process [context]. Only tests override [name]
         * so their files can be reopened independently of the user's real planner.
         */
        fun open(context: Context, name: String = "planner.db"): PlannerDatabase =
            Room.databaseBuilder(context.applicationContext, PlannerDatabase::class.java, name)
                .addCallback(durableWrites)
                .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7)
                .build()
    }
}
