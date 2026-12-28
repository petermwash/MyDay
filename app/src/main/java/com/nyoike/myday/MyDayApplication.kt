package com.nyoike.myday

import android.app.Application
import androidx.activity.ComponentActivity
import com.nyoike.myday.access.*
import com.nyoike.myday.day.data.AppearanceStore
import com.nyoike.myday.day.data.PlannerDatabase
import com.nyoike.myday.day.data.RoomPlannerRepository
import com.nyoike.myday.day.model.PlannerRepository
import com.nyoike.myday.habits.data.RoomHabitRepository
import com.nyoike.myday.business.data.RoomBusinessRepository
import com.nyoike.myday.business.data.scheduleMonthReports
import com.nyoike.myday.business.model.BusinessRepository
import com.nyoike.myday.habits.model.HabitRepository

/**
 * Process-level dependency owner. Feature ViewModels receive shared repositories through
 * constructor injection. The database lives across Activity recreation without holding
 * a screen, and Room opens the physical file on the first background query.
 *
 * Instrumentation supplies its own application subclass and isolated files so running
 * the interaction suite cannot seed, edit or clear someone's personal schedule.
 */
open class MyDayApplication : Application() {
    /** Isolated test applications never schedule production work or use a pre-existing worker. */
    open val backgroundReports: Boolean = true

    /** Schedule an offline catch-up once per install. Foreground refresh survives scheduler unavailability. */
    override fun onCreate() {
        super.onCreate()
        if (backgroundReports) {
            try {
                scheduleMonthReports(this)
            } catch (_: IllegalStateException) {
                // Business still refreshes on launch and rollover if the scheduler cannot initialize.
            }
        }
    }

    /**
     * Install the system verifier for this Activity before it starts. An authentication
     * result can survive configuration changes, so reattach the pending challenge type.
     * Only the isolated test application replaces this factory.
     */
    internal open fun authenticator(
        host: ComponentActivity, initial: Challenge, result: (Challenge, Verification) -> Unit,
    ): DeviceAuthenticator = AndroidAuthenticator(host, initial, result)

    /** Separate appearance preferences keep theme changes independent of Room invalidation. */
    open val appearance: AppearanceStore? by lazy { AppearanceStore(this) }

    /** Opens one shared pool lazily so plan and habit invalidations stay coordinated. */
    private val database by lazy { PlannerDatabase.open(this) }

    /** Ledger and settlements use the same private connection pool as plans and habits. */
    open val business: BusinessRepository by lazy { RoomBusinessRepository(database.business()) }

    /** Both destinations read and mutate the same habit history. */
    open val habits: HabitRepository by lazy { RoomHabitRepository(database.habits()) }

    /** Reuses the shared pool for the clock and the planner editor. */
    open val planner: PlannerRepository by lazy {
        RoomPlannerRepository(database.plans())
    }
}
