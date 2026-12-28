package com.nyoike.myday.day.data

import com.nyoike.myday.day.model.ActivitySlot
import com.nyoike.myday.day.model.PlanItem
import com.nyoike.myday.day.model.PlannerRepository
import com.nyoike.myday.day.model.Track
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Maps Room snapshots into immutable domain records. The database owns committed data,
 * so there is no application cache to update or reconcile after a failed write.
 *
 * @property dao Process-scoped access to the planner table.
 * @property zone Samples the current zone at a timed save. Tests can substitute a fixed zone.
 */
internal class RoomPlannerRepository(
    private val dao: PlanDao,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : PlannerRepository {
    /**
     * Restricts work to the requested local dates. Conversion runs off the UI thread.
     * A change elsewhere in the same table may invalidate the SQL query, but an equal
     * result does not restart the visible agenda's transitions.
     */
    override fun observe(first: LocalDate, last: LocalDate): Flow<List<PlanItem>> {
        require(!last.isBefore(first))
        return dao.watch(first.toEpochDay(), last.toEpochDay())
            .map { rows -> rows.map { it.toItem() } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    /**
     * Encodes the form in one transaction. A task has no activity columns and an anytime
     * task has no zone. The DAO preserves an existing time zone and completion on edits.
     */
    override suspend fun save(item: PlanItem) {
        val slot = item.activity
        dao.save(PlanRow(
            id = item.id, day = item.date.toEpochDay(), title = item.title, notes = item.notes,
            startMinute = slot?.start?.minuteIndex(), endMinute = slot?.end?.minuteIndex(),
            nextDay = slot?.nextDay == true, track = slot?.track?.code(),
            dueMinute = item.due?.minuteIndex(), done = item.done,
            zoneId = if (slot != null || item.due != null) zone().id else null,
        ))
    }

    /** Confirms that SQLite matched exactly one row before acknowledging a completion change. */
    override suspend fun setDone(id: String, done: Boolean) {
        check(dao.setDone(id, done) == 1) { "Plan no longer exists" }
    }
}

/** Converts a minute-precision time to a local offset without silently rounding seconds. */
private fun LocalTime.minuteIndex(): Int {
    require(second == 0 && nano == 0)
    return hour * 60 + minute
}

/** Restores local minutes with range checks. Invalid persisted data must surface as a read error. */
private fun Int.localTime(): LocalTime = LocalTime.ofSecondOfDay(toLong() * 60)

/** Stable storage codes let the label or ordering of a clock band change independently. */
private fun Track.code(): String = when (this) {
    Track.Focus -> "focus"
    Track.Collaboration -> "collaboration"
    Track.Rest -> "rest"
}

/**
 * Rebuilds exactly one task or activity. An incomplete slot or unknown category fails the
 * read rather than dropping an item or exposing private text in an exception message.
 * The local date and clock time remain as entered even after a device zone change.
 */
private fun PlanRow.toItem(): PlanItem {
    val slot = if (startMinute == null) {
        require(endMinute == null && !nextDay && track == null)
        null
    } else {
        ActivitySlot(
            startMinute.localTime(), requireNotNull(endMinute).localTime(), nextDay,
            Track.entries.single { it.code() == track },
        )
    }
    return PlanItem(id, LocalDate.ofEpochDay(day), title, notes, slot, dueMinute?.localTime(), done)
}
