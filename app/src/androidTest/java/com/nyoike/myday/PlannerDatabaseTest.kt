package com.nyoike.myday

import android.content.pm.ApplicationInfo
import androidx.core.net.toUri
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nyoike.myday.day.data.PlannerDatabase
import com.nyoike.myday.day.data.RoomPlannerRepository
import com.nyoike.myday.habits.data.RoomHabitRepository
import com.nyoike.myday.habits.model.*
import com.nyoike.myday.business.data.RoomBusinessRepository
import com.nyoike.myday.business.data.AndroidLedgerFiles
import com.nyoike.myday.business.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.nyoike.myday.day.model.ActivitySlot
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.Track
import com.nyoike.myday.day.model.agenda
import com.nyoike.myday.day.model.arcs
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import com.nyoike.myday.day.model.PlanChange
import com.nyoike.myday.day.model.PlanConflict
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/**
 * Exercises real SQLite files with the production DAO, mapper and upgrade registry.
 * Opening a second pool without carrying a ViewModel forces a disk read. The tests run
 * both on an Android device and on the native SQLite implementation in the host suite.
 */
@RunWith(AndroidJUnit4::class)
class PlannerDatabaseTest {
    /** Builds previous versions from the committed JSON and verifies tables and indexes. */
    @get:Rule
    val migrations = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), PlannerDatabase::class.java)

    /** App-private test context for temporary SQLite files. */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Unique disposable name. No path in this suite references the production file. */
    private val file = "upgrade-${UUID.randomUUID()}.db"

    /** Far enough from today to catch a query that accidentally hardcodes the current date. */
    private val day = LocalDate.now().plusDays(90)

    /** One colliding title with identifiable notes and a midnight continuation. */
    private val shift = PlanItem(
        "shift", day, "Delivery", "Return the keys",
        ActivitySlot(LocalTime.of(23, 30), LocalTime.of(0, 30), true, Track.Collaboration),
        zoneId = "Africa/Nairobi",
    )

    /** Cleans up this fixture only, even when a migration or assertion fails. */
    @After
    fun removeFixture() {
        context.deleteDatabase(file)
    }

    /**
     * Opens and closes each independent pool on an IO thread. Bounding [check] prevents a
     * missing first emission from stalling the whole suite. The finally block closes on failure.
     */
    private fun withDatabase(check: suspend (PlannerDatabase) -> Unit) = runBlocking(Dispatchers.IO) {
        val database = PlannerDatabase.open(context, file)
        try {
            withTimeout(15_000) { check(database) }
        } finally {
            database.close()
        }
    }

    /**
     * Persists three kinds of entry, including equal titles. Replay a stale write after
     * completion and verify a different device zone cannot move the original. Then move
     * and edit the records and reopen again to check the old arc and date disappeared.
     */
    @Test
    fun savedPlansSurviveReopeningAndRemainEditable() {
        val anytime = PlanItem("any", day, "Delivery")
        val due = anytime.copy(id = "due", due = LocalTime.of(9, 17), notes = "Check stock", zoneId = "Asia/Tokyo")
        val moved = due.copy(date = day.plusDays(8))
        val changed = shift.copy(
            title = "Morning shift", done = true,
            activity = ActivitySlot(LocalTime.of(11, 45), LocalTime.of(12, 15), false, Track.Focus),
        )
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            assertTrue(store.observe(day).first().isEmpty())
            listOf(shift, anytime, due).forEach { store.commit(PlanChange(null, it)) }
            store.commit(PlanChange(shift, shift.copy(done = true)))
            try {
                store.commit(PlanChange(null, shift))
                fail("A stale retry overwrote completion")
            } catch (_: PlanConflict) {
                assertTrue(db.plans().find(shift.id)!!.done)
            }
        }
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            val rows = store.observe(day).first()
            assertEquals(listOf(due, shift.copy(done = true), anytime), rows.agenda(day))
            assertEquals(shift.copy(done = true), store.observe(day.plusDays(1)).first().single())
            assertEquals(15f, rows.arcs(day, false).single().sweepDegrees)
            assertNull(db.plans().find(anytime.id)!!.zoneId)
            store.commit(PlanChange(due, moved))
            store.commit(PlanChange(shift.copy(done = true), changed))
        }
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            val rows = store.observe(day).first()
            assertEquals(listOf(changed, anytime), rows.agenda(day))
            assertEquals("Africa/Nairobi", db.plans().find(shift.id)!!.zoneId)
            assertEquals(moved, store.observe(moved.date).first().single())
            assertTrue(store.observe(day.plusDays(1)).first().isEmpty())
            assertEquals(7.5f, rows.arcs(day, false).single().sweepDegrees)
            assertEquals(0f, rows.arcs(day, false).single().startDegrees)
        }
    }

    /** Adjacent days exclude an exact midnight end and include separate equal-time identities. */
    @Test
    fun indexedWindowKeepsPositiveCarryOverOnly() {
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            val midnight = shift.copy(id = "ends", activity = shift.activity!!.copy(end = LocalTime.MIDNIGHT))
            val duplicate = shift.copy(id = "other")
            val tomorrow = PlanItem("task", day.plusDays(1), "Delivery")
            listOf(midnight, shift, duplicate, tomorrow).forEach { store.commit(PlanChange(null, it)) }
            assertEquals(3, store.observe(day).first().size)
            assertEquals(listOf(duplicate, shift, tomorrow), store.observe(tomorrow.date).first())
            assertEquals(4, store.observe(day, tomorrow.date).first().size)
            store.commit(PlanChange(shift, shift.copy(done = true)))
            store.commit(PlanChange(shift, shift.copy(done = true)))
            assertEquals(listOf(shift.id), store.observe(day).first().filter { it.done }.map { it.id })
            store.commit(PlanChange(shift.copy(done = true), shift))
            assertTrue(store.observe(day).first().none { it.done })
        }
    }

    /**
     * Verifies that the packaged legacy, cloud and device-transfer policies each exclude
     * the full database directory, including journals, alongside the manifest opt-out.
     */
    @Test
    fun backupAndTransferExcludePlannerFiles() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val protected = mutableSetOf<String>()
        for (resource in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            context.resources.getXml(resource).use { parser ->
                var parent = ""
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType != XmlPullParser.START_TAG) continue
                    when (parser.name) {
                        "full-backup-content", "cloud-backup", "device-transfer" -> parent = parser.name
                        "exclude" -> if (parser.getAttributeValue(null, "domain") == "database" &&
                            parser.getAttributeValue(null, "path") == ".") protected += parent
                    }
                }
            }
        }
        assertEquals(setOf("full-backup-content", "cloud-backup", "device-transfer"), protected)
    }

    /**
     * Migrates a populated baseline instead of only testing empty creation. Unknown zones
     * stay null. Schema validation checks the compound index, then production queries check
     * all user fields, completion, cross-date clipping and an edit on the upgraded store.
     */
    @Test
    fun upgradePreservesCompletedOvernightAndTask() {
        migrations.createDatabase(file, 1).use { old ->
            old.execSQL(
                """INSERT INTO plans (id, day, title, notes, startMinute, endMinute,
                    nextDay, track, dueMinute, done) VALUES (?, ?, ?, ?, 1410, 30, 1, 'collaboration', NULL, 1)""",
                arrayOf<Any>(shift.id, day.toEpochDay(), shift.title, shift.notes),
            )
            old.execSQL(
                """INSERT INTO plans (id, day, title, notes, nextDay, dueMinute, done)
                    VALUES ('task', ?, 'Order', '', 0, 75, 0)""",
                arrayOf(day.toEpochDay()),
            )
        }
        migrations.runMigrationsAndValidate(file, 2, true, PlannerDatabase.migration1To2).close()
        migrations.runMigrationsAndValidate(file, 3, true, PlannerDatabase.migration2To3).close()
        migrations.runMigrationsAndValidate(file, 4, true, PlannerDatabase.migration3To4).close()
        migrations.runMigrationsAndValidate(file, 5, true, PlannerDatabase.migration4To5).close()
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            val task = PlanItem("task", day, "Order", due = LocalTime.of(1, 15), zoneId = null)
            assertEquals(listOf(task, shift.copy(done = true, zoneId = null)), store.observe(day).first().agenda(day))
            assertEquals(shift.copy(done = true, zoneId = null), store.observe(day.plusDays(1)).first().single())
            assertNull(db.plans().find(shift.id)!!.zoneId)
            store.commit(PlanChange(task, task.copy(title = "Order stock")))
            assertEquals("Order stock", db.plans().find(task.id)!!.title)
        }
    }

    /**
     * Removing the shared row hides both dates across a reopen. Reapplying its inverse
     * restores notes and the original zone exactly once. A stale move then fails.
     */
    @Test
    fun deleteAndConditionalRestoreSurviveReopening() {
        val change = PlanChange(shift, null)
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            store.commit(change.inverse())
            store.commit(change)
        }
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            assertTrue(store.observe(day, day.plusDays(1)).first().isEmpty())
            store.commit(change.inverse())
            store.commit(change.inverse())
            assertEquals(shift, store.observe(day.plusDays(1)).first().single())
            val move = PlanChange(shift, shift.copy(date = day.plusDays(12)))
            store.commit(move)
            store.commit(PlanChange(move.after, move.after!!.copy(notes = "New instructions")))
            try {
                store.commit(move.inverse())
                fail("Stale undo replaced a newer note")
            } catch (_: PlanConflict) {
                assertEquals("New instructions", db.plans().find(shift.id)!!.notes)
            }
        }
    }

    /** Two choices within the repeated hour must remain distinct after a real database close. */
    @Test
    fun repeatedHourRetainsTheSelectedOccurrence() {
        val fall = LocalDate.of(2026, 11, 1)
        val task = PlanItem("due", fall, "Call", due = LocalTime.of(1, 20),
            zoneId = "America/New_York", startOffset = -18000)
        val second = shift.copy(date = fall, activity = ActivitySlot(
            LocalTime.of(1, 15), LocalTime.of(1, 45), false, Track.Rest),
            zoneId = task.zoneId, startOffset = -18000, endOffset = -18000)
        withDatabase { db ->
            val store = RoomPlannerRepository(db.plans())
            for (item in listOf(task, second)) store.commit(PlanChange(null, item))
        }
        withDatabase { db ->
            assertEquals(listOf(task, second), RoomPlannerRepository(db.plans()).observe(fall).first())
        }
    }

    /**
     * Replays creation, an absolute total, a correction and a clear. The same key
     * survives reopen, with a distinct target and weekday mask on the following day.
     */
    @Test
    fun habitRevisionsAndCorrectionsSurviveReopen() {
        val past = LocalDate.of(2024, 2, 29)
        val next = past.plusDays(1)
        val original = HabitRule(past, "Walk", target = 10, unit = "minutes")
        val revised = original.copy(from = next, target = 30, weekdays = setOf(next.dayOfWeek), end = next)
        withDatabase { db ->
            val store = RoomHabitRepository(db.habits())
            assertTrue(store.observe().first().isEmpty())
            repeat(2) { store.revise("h", null, original) }
            repeat(2) { store.record("h", past, next, original, null, CheckIn(3)) }
            repeat(2) { store.revise("h", original, revised) }
            repeat(2) { store.record("h", past, next, original, CheckIn(3), CheckIn(10)) }
            store.record("h", next, next, revised, null, CheckIn(15))
        }
        withDatabase { db ->
            val store = RoomHabitRepository(db.habits())
            val habit = store.observe().first().single()
            assertEquals(listOf(original, revised), habit.rules)
            assertEquals(mapOf(past to CheckIn(10), next to CheckIn(15)), habit.logs)
            assertEquals(Streaks(1, 1), habit.streaks(next))
            repeat(2) { store.record("h", next, next, revised, CheckIn(15), null) }
        }
        withDatabase { db ->
            val habit = RoomHabitRepository(db.habits()).observe().first().single()
            assertEquals(mapOf(past to CheckIn(10)), habit.logs)
            assertEquals(Outcome.Unlogged, habit.outcome(next, next))
        }
    }

    /** Racing observations, stale revisions and unsafe backdating all leave confirmed results intact. */
    @Test
    fun protectedHabitWritesAndScheduleConflicts() {
        val start = LocalDate.of(2026, 12, 31)
        val next = start.plusDays(1)
        val limit = HabitRule(start, "Soda", goal = Goal.Break, target = 0)
        val yes = CheckIn(0, confirmed = true)
        val paused = limit.copy(from = next, mode = HabitMode.Paused)
        withDatabase { db ->
            val store = RoomHabitRepository(db.habits())
            store.revise("id", null, limit)
            store.record("id", start, start, limit, null, yes)
            assertTrue(runCatching { store.record("id", start, start, limit, null, CheckIn(1)) }
                .exceptionOrNull() is HabitConflict)
            assertTrue(runCatching { store.record("id", next, start, limit, null, yes) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { store.revise("id", limit, limit.copy(target = 5)) }
                .exceptionOrNull() is HabitConflict)
            store.revise("id", limit, paused)
            assertTrue(runCatching { store.record("id", next, next, limit, null, yes) }
                .exceptionOrNull() is HabitConflict)
            assertTrue(runCatching { store.record("id", next, next, paused, null, yes) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { store.revise("id", limit, paused.copy(mode = HabitMode.Archived)) }
                .exceptionOrNull() is HabitConflict)
        }
        withDatabase { db ->
            val habit = RoomHabitRepository(db.habits()).observe().first().single()
            assertEquals(mapOf(start to yes), habit.logs)
            assertEquals(listOf(limit, paused), habit.rules)
            assertEquals(Streaks(1, 1), habit.streaks(next.plusWeeks(1)))
        }
    }

    /** Upgrade an actual populated v4 file. Both habit and planner histories must remain queryable. */
    @Test
    fun ledgerUpgradePreservesSchedulesAndCheckIns() {
        val epoch = day.toEpochDay()
        migrations.createDatabase(file, 4).use { db ->
            db.execSQL("INSERT INTO plans (id,day,title,notes,nextDay,done) VALUES ('t',?,'Order','',0,1)",
                arrayOf(epoch))
            db.execSQL("INSERT INTO habits (id) VALUES ('h')")
            db.execSQL("""INSERT INTO habit_rules (habitId,firstDay,name,isLimit,target,unit,days,mode)
                VALUES ('h',?,'Walk',0,1,'',127,'active')""", arrayOf(epoch))
            db.execSQL("INSERT INTO habit_logs (habitId,day,amount,confirmed,excused) VALUES ('h',?,1,0,0)",
                arrayOf(epoch))
        }
        withDatabase { db ->
            assertNull(RoomBusinessRepository(db.business()).observe().first())
            assertEquals("Order", RoomPlannerRepository(db.plans()).observe(day).first().single().title)
            assertEquals(Outcome.Met, RoomHabitRepository(db.habits()).observe().first().single().outcome(day, day))
        }
    }

    /** Two simultaneous commands against the same debt cannot both spend the last outstanding cents. */
    @Test
    fun duplicateAndRacingPaymentsReconcileAfterReopen() {
        val business = SetupDraft(id = "b").profile()
        val sale = Entry("a", day, EntryType.Income, 500_000, "Repair", cash = 300_000, party = "Taylor")
        val payment = Entry("p", day.plusDays(1), EntryType.Settlement, 200_000, "Collected", source = sale.id)
        withDatabase { db ->
            val store = RoomBusinessRepository(db.business())
            repeat(2) { store.create(business) }
            repeat(2) { store.append(business, sale) }
            assertTrue(runCatching { store.append(business, sale.copy(amount = 600_000)) }
                .exceptionOrNull() is LedgerIssue)
            val attempts = coroutineScope {
                listOf(payment, payment.copy(id = "q")).map { row ->
                    async { runCatching { store.append(business, row) } }
                }.map { it.await() }
            }
            assertEquals(1, attempts.count { it.isSuccess })
            assertEquals(1, attempts.count { it.exceptionOrNull() is LedgerIssue })
        }
        withDatabase { db ->
            val store = RoomBusinessRepository(db.business())
            val book = requireNotNull(store.observe().first())
            assertEquals(2, book.entries.size)
            assertEquals(200_000L, book.report(day).receivable)
            assertEquals(0L, book.report(payment.date).receivable)
            assertEquals(200_000L, book.report(payment.date).cashChange)
            assertEquals(0L, book.report(payment.date).profit)
            store.append(business, book.entries.last())
            assertEquals(book, store.observe().first())
        }
    }

    /**
     * Exercises the actual Android resolver streams and platform cipher with a disposable
     * private document. Restoring its contents into a new Room file must preserve both
     * the original charge and the linked payment. No picker or external storage is needed.
     */
    @Test
    fun encryptedDocumentRestoresLinkedPayments() {
        val document = File.createTempFile("ledger-", ".myday", context.cacheDir)
        val password = UUID.randomUUID().toString().toCharArray()
        val bill = Entry("sale", day, EntryType.Income, 10_000, "Service", cash = 0, party = "Client")
        val paid = Entry("paid", day.plusDays(1), EntryType.Settlement, 6_000, "Receipt", source = bill.id)
        val expected = Ledger(SetupDraft().profile(), listOf(bill, paid))
        try {
            val restored = runBlocking(Dispatchers.IO) {
                val files = AndroidLedgerFiles(context.contentResolver)
                val uri = document.toUri().toString()
                files.export(uri, expected, password)
                files.read(uri, password)
            }
            withDatabase { db -> RoomBusinessRepository(db.business()).restore(restored) }
            withDatabase { db ->
                val actual = requireNotNull(RoomBusinessRepository(db.business()).observe().first())
                assertEquals(expected, actual)
                assertEquals(4_000L, actual.report(paid.date).receivable)
                assertEquals(0L, actual.report(paid.date).profit)
            }
        } finally {
            password.fill(' ')
            document.delete()
        }
    }

    /** Imported periods, IDs and child links survive reopening. Divergent and shorter files leave no partial changes. */
    @Test
    fun restoreOnlyExtendsIdenticalHistory() {
        val profile = SetupDraft(id = "test").profile()
        val cost = Entry("bill", day, EntryType.Expense, 10_000, "Rent", cash = 0, party = "Landlord",
            coversFrom = day, coversTo = day.plusDays(2))
        val paid = Entry("pay", day.plusDays(1), EntryType.Settlement, 8_000, "Transfer", source = cost.id)
        val first = Ledger(profile, listOf(cost))
        val full = Ledger(profile, listOf(cost, paid))
        withDatabase { db ->
            val store = RoomBusinessRepository(db.business())
            store.restore(first)
            repeat(2) { store.restore(full) }
            for (bad in listOf(first, full.copy(business = profile.copy(currency = "USD")),
                full.copy(entries = listOf(cost.copy(note = "Changed"), paid)),
                full.copy(entries = full.entries + paid.copy(id = "x")))) {
                assertTrue(runCatching { store.restore(bad) }.exceptionOrNull() is LedgerIssue)
            }
        }
        withDatabase { db ->
            val reopened = requireNotNull(RoomBusinessRepository(db.business()).observe().first())
            assertEquals(full, reopened)
            assertEquals(2_000L, reopened.report(day.plusDays(2)).payable)
            assertEquals(3_333L, reopened.report(day.plusDays(2)).expenses)
        }
    }
}
