package com.nyoike.myday

import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlanChange
import com.nyoike.myday.day.model.PlanConflict
import com.nyoike.myday.day.model.PlannerRepository
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.ExternalResource

/**
 * Gives plain JVM ViewModel tests an immediate main dispatcher. Tests can suspend a save
 * explicitly and inspect intermediate UI state without sleeping or starting Android.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : ExternalResource() {
    /** Installs a fresh dispatcher before the first ViewModel is constructed. */
    override fun before() = Dispatchers.setMain(UnconfinedTestDispatcher())

    /** Restores the platform dispatcher even if a test failed. */
    override fun after() = Dispatchers.resetMain()
}

/** Controllable storage for failure and timing scenarios. File-backed tests exercise the real SQL. */
internal class PlannerFixture : PlannerRepository {
    /** Accepted records, keyed by the same stable IDs used in production. */
    val rows = MutableStateFlow<List<PlanItem>>(emptyList())

    /** Every requested start day, used to detect unnecessary resubscriptions. */
    val windows = mutableListOf<LocalDate>()

    /** Optional barrier for testing double submission and a closed Activity during a write. */
    var gate: CompletableDeferred<Unit>? = null

    /** Simulates unavailable storage on read without inventing an empty schedule. */
    var failReads = false

    /** Fails mutations before they affect the observable snapshot. */
    var failWrites = false

    /** Number of submission attempts, including rejections. */
    var writes = 0

    /** Mirrors the inclusive window with positive carry-over for ViewModel navigation tests. */
    override fun observe(first: LocalDate, last: LocalDate): Flow<List<PlanItem>> {
        windows += first
        if (failReads) return flow { throw IOException() }
        return rows.map { all ->
            all.filter { it.date in first..last ||
                (it.date < first && it.endsAt()?.isAfter(first.atStartOfDay()) == true) }
        }
    }

    /** Simulates the same conditional transaction as SQLite, optionally delaying or rejecting it. */
    override suspend fun commit(change: PlanChange) {
        writes++
        gate?.await()
        if (failWrites) throw IOException()
        val current = rows.value.find { it.id == change.id }
        if (current == change.after) return
        if (current != change.before) throw PlanConflict()
        rows.value = rows.value.filterNot { it.id == change.id } + listOfNotNull(change.after)
    }
}
