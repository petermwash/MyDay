package com.nyoike.myday

import android.content.pm.ApplicationInfo
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nyoike.myday.day.data.PlannerDatabase
import com.nyoike.myday.day.data.RoomPlannerRepository
import com.nyoike.myday.day.model.ActivitySlot
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.Track
import com.nyoike.myday.day.model.agenda
import com.nyoike.myday.day.model.arcs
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
}
