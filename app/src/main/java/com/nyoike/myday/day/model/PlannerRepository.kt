package com.nyoike.myday.day.model

import java.io.Serializable
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * Persistence boundary shared by Day and the editor. Consumers observe snapshots, never
 * mutable database objects. A suspended command returns only after a successful commit.
 * Failures propagate to the caller, which can offer retry without discarding user input.
 */
interface PlannerRepository {
    /**
     * Observes all plans touching [first] through [last], including an earlier start whose
     * end falls inside the window. The end of each activity is exclusive. Cancelling the
     * collection releases the observer when navigation or a changed draft moves the window.
     */
    fun observe(first: LocalDate, last: LocalDate = first): Flow<List<PlanItem>>

    /**
     * Atomically applies [change] only if its original value still matches storage. Exact
     * replays succeed without writing. A stale edit or undo throws [PlanConflict] rather
     * than overwriting newer work. A failed transaction leaves the previous state intact.
     */
    suspend fun commit(change: PlanChange)
}

/**
 * One reversible operation on a single identity. Room compares the entire expected row
 * inside its transaction. This guards both halves of overnight plans and all their notes.
 *
 * @property before Expected row, null on creation or restoration of a deleted item.
 * @property after Desired row, null on deletion or when reversing an insertion.
 */
data class PlanChange(val before: PlanItem?, val after: PlanItem?) : Serializable {
    init {
        require(before != null || after != null)
        require(before == null || after == null || before.id == after.id)
    }

    /** Stable row identity shared by both directions of the change. */
    val id: String get() = (before ?: requireNotNull(after)).id

    /** Swaps the required and resulting rows for a conditional undo, including the original ID. */
    fun inverse(): PlanChange = PlanChange(after, before)
}

/** A stale command found a different stored row. The message omits private planner fields. */
class PlanConflict : IllegalStateException("The plan has changed")
