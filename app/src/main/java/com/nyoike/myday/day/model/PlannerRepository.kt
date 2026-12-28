package com.nyoike.myday.day.model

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
     * Inserts or edits [item] by stable ID. A later edit preserves independently recorded
     * completion. Repeating the same command after an interrupted acknowledgement is safe.
     */
    suspend fun save(item: PlanItem)

    /** Writes [done] for [id] only. A missing row fails instead of silently reporting success. */
    suspend fun setDone(id: String, done: Boolean)
}
