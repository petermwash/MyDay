package com.nyoike.myday

import android.app.Application
import com.nyoike.myday.day.data.AppearanceStore
import com.nyoike.myday.day.data.PlannerDatabase
import com.nyoike.myday.day.data.RoomPlannerRepository
import com.nyoike.myday.day.model.PlannerRepository

/**
 * Process-level dependency owner. Both ViewModels receive the same repository through
 * constructor injection. The database lives across Activity recreation without holding
 * a screen, and Room opens the physical file on the first background query.
 *
 * Instrumentation supplies its own application subclass and isolated files so running
 * the interaction suite cannot seed, edit or clear someone's personal schedule.
 */
open class MyDayApplication : Application() {
    /** Separate appearance preferences keep theme changes independent of Room invalidation. */
    open val appearance: AppearanceStore? by lazy { AppearanceStore(this) }

    /** Lazily creates exactly one production store for this application process. */
    open val planner: PlannerRepository by lazy {
        RoomPlannerRepository(PlannerDatabase.open(this).plans())
    }
}
