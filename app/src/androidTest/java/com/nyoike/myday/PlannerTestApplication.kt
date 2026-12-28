package com.nyoike.myday

import android.app.Application
import androidx.activity.ComponentActivity
import com.nyoike.myday.access.*
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import com.nyoike.myday.day.data.PlannerDatabase
import com.nyoike.myday.day.data.RoomPlannerRepository
import com.nyoike.myday.day.model.PlannerRepository
import com.nyoike.myday.habits.data.RoomHabitRepository
import com.nyoike.myday.business.data.RoomBusinessRepository
import com.nyoike.myday.business.model.BusinessRepository
import com.nyoike.myday.habits.model.HabitRepository
import java.util.UUID
import org.junit.rules.ExternalResource

/** Test-only application. Access without a fixture fails before opening any production file. */
class PlannerTestApplication : MyDayApplication() {
    /** Never start a personal ledger worker while tests are using temporary databases. */
    override val backgroundReports: Boolean = false

    /** A real lock challenge can be driven deterministically without changing device enrollment. */
    internal var challengeHandler: ((Challenge, (Challenge, Verification) -> Unit) -> Unit)? = null

    /** Use a test verifier only in this test APK. Existing interaction suites unlock their own empty fixtures. */
    override fun authenticator(
        host: ComponentActivity, initial: Challenge, result: (Challenge, Verification) -> Unit,
    ) = DeviceAuthenticator { challenge ->
        val handler = challengeHandler
        if (handler == null) result(challenge, Verification.Verified) else handler(challenge, result)
    }

    /** Disable production preferences. Storage behavior has its own disposable DataStore test. */
    override val appearance: com.nyoike.myday.day.data.AppearanceStore? = null

    /** Injected by [PlannerFileRule] before the Compose Activity starts. */
    override lateinit var planner: PlannerRepository

    /** The navigation host must observe only the isolated fixture, including after reopen. */
    override lateinit var habits: HabitRepository

    /** Prevent tests from opening personal business data on a device. */
    override lateinit var business: BusinessRepository
}

/** Ensures installed interaction tests receive the same isolated application as Robolectric. */
class PlannerTestRunner : AndroidJUnitRunner() {
    /** Replaces only the application class. Keep the target APK's loader, package and resources. */
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, PlannerTestApplication::class.java.name, context)
}

/**
 * A fresh on-disk Room database per interaction test, installed before the Activity rule.
 * Closing and reopening the file exercises persistence without sharing a connection pool.
 */
class PlannerFileRule : ExternalResource() {
    /** Unique filename, distinct from the production planner even when tests are interrupted. */
    private val name = "interaction-${UUID.randomUUID()}.db"

    /** Test target supplied by the dedicated runner on Android and host configuration on the JVM. */
    private val app: PlannerTestApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlannerTestApplication

    /** The currently open pool, closed after the Activity's observers have been cancelled. */
    private lateinit var database: PlannerDatabase

    /** Initializes the same repository implementation the launcher receives in production. */
    override fun before() {
        database = PlannerDatabase.open(app, name)
        app.planner = RoomPlannerRepository(database.plans())
        app.habits = RoomHabitRepository(database.habits())
        app.business = RoomBusinessRepository(database.business())
    }

    /** Simulates a fresh process's database and repository after the previous Activity finishes. */
    fun reopen() {
        database.close()
        before()
    }

    /** Only the randomly named fixture and its SQLite sidecars are removed. */
    override fun after() {
        database.close()
        app.deleteDatabase(name)
    }
}
