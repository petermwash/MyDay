package com.nyoike.myday.day.model

import java.io.Serializable
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Fixed concentric track order. The palette and hit geometry both use this ordering. */
enum class Track {
    /** Inner violet band for individual work. */
    Focus,
    /** Middle orange band for time with others. */
    Collaboration,
    /** Outer blue-green band for recovery. */
    Rest,
}

/**
 * A single local interval that can cross midnight once. All boundaries have minute precision.
 *
 * @property start Inclusive local start on the item's date.
 * @property end Exclusive local end, interpreted using [nextDay].
 * @property nextDay Whether the end is on the following date, including exactly midnight.
 * @property track Category that determines the band and color of every visible segment.
 * @throws IllegalArgumentException if the interval is empty, backwards or longer than one day.
 */
data class ActivitySlot(
    val start: LocalTime,
    val end: LocalTime,
    val nextDay: Boolean,
    val track: Track,
) : Serializable {
    init {
        require(durationMinutes(start, end, nextDay) in 1..1440)
        require(start.toSecondOfDay() % 60 == 0 && end.toSecondOfDay() % 60 == 0)
        require(start.nano == 0 && end.nano == 0)
    }
}

/**
 * The record shared by Day, agenda and calendar. Projection never copies an item into storage.
 *
 * @property id Stable identity across edits, overlapping titles and midnight splits.
 * @property date Start date for an activity or intended calendar day for a task.
 * @property title Trimmed, nonempty name.
 * @property notes Optional free text shown when the agenda row is expanded.
 * @property activity Null for tasks. Only timed activities occupy the dial.
 * @property due Optional time for a task. It does not imply a duration.
 * @property done Completion applies to all views and both sides of an overnight activity.
 * @property zoneId Zone in which the clock times were entered. Null for anytime tasks or legacy rows.
 * @property startOffset Chosen UTC offset in seconds for a repeated start or due minute, otherwise null.
 * @property endOffset Independently chosen offset for a repeated activity end, otherwise null.
 *
 * Serializable allows Android to restore one undo operation and a confirmation across recreation.
 */
data class PlanItem(
    val id: String,
    val date: LocalDate,
    val title: String,
    val notes: String = "",
    val activity: ActivitySlot? = null,
    val due: LocalTime? = null,
    val done: Boolean = false,
    val zoneId: String? = if (activity != null || due != null) ZoneId.systemDefault().id else null,
    val startOffset: Int? = null,
    val endOffset: Int? = null,
) : Serializable {
    init {
        require(id.isNotBlank() && title.isNotBlank())
        require(activity == null || due == null)
    }

    /** Resolves a timed start on the owner's date. Tasks return null, even with a due time. */
    fun startsAt(): LocalDateTime? = activity?.let { date.atTime(it.start) }

    /** Resolves an exclusive end without inferring overnight intent from a backwards time. */
    fun endsAt(): LocalDateTime? = activity?.let {
        date.plusDays(if (it.nextDay) 1 else 0).atTime(it.end)
    }

    /**
     * Compares concrete instants when both activities have a zone. Different occurrences
     * of a repeated hour may draw in the same lane group without a real conflict. For an
     * unknown legacy zone, compare local boundaries. Adjacent blocks never conflict.
     */
    fun overlaps(other: PlanItem): Boolean {
        if (id == other.id || activity == null || other.activity == null) return false
        if (zoneId == null || other.zoneId == null) {
            return startsAt()!! < other.endsAt()!! && other.startsAt()!! < endsAt()!!
        }
        return boundaryInstant(false) < other.boundaryInstant(true) &&
            other.boundaryInstant(false) < boundaryInstant(true)
    }
}

/**
 * Computes wall-clock minutes for editable boundaries, retaining invalid negative values
 * so the form can ask the user to explicitly choose the following day.
 *
 * @param start Local start, at minute precision.
 * @param end Local end, at minute precision.
 * @param nextDay Adds exactly one calendar day in the local schedule.
 */
fun durationMinutes(start: LocalTime, end: LocalTime, nextDay: Boolean): Int =
    (end.toSecondOfDay() - start.toSecondOfDay()) / 60 + if (nextDay) 1440 else 0

/**
 * Editable fields, including temporary invalid combinations and inactive controls.
 * The two modes share text and date. Switching back restores the user's times.
 * Serializable is used only for the bounded, unfinished form in Android saved state.
 *
 * @property id Assigned once on open, reused for an edit or retried save.
 * @property date Selected day at creation, editable independently of the underlying screen.
 * @property title Untrimmed entry, bounded by the editor to 120 characters.
 * @property notes Optional description, bounded to 2000 characters.
 * @property timed True for an activity, false for a task.
 * @property start Activity start or optional task deadline.
 * @property end Independently adjustable activity end.
 * @property nextDay Explicit overnight choice. Ignored for tasks.
 * @property hasDue Whether to keep the chosen deadline when saving a task.
 * @property track Selected activity category, remembered when temporarily switching to tasks.
 * @property done Existing completion, preserved when the user edits other fields.
 * @property zoneId Original time zone or the device zone sampled when this form opened.
 * @property startOffset Explicit first or second occurrence of a repeated start or due minute.
 * @property endOffset Explicit occurrence for an ambiguous end. Rechecked independently.
 */
data class PlannerDraft(
    val id: String,
    val date: LocalDate,
    val title: String = "",
    val notes: String = "",
    val timed: Boolean = true,
    val start: LocalTime = LocalTime.of(9, 0),
    val end: LocalTime = LocalTime.of(10, 30),
    val nextDay: Boolean = false,
    val hasDue: Boolean = false,
    val track: Track = Track.Focus,
    val done: Boolean = false,
    val zoneId: String = ZoneId.systemDefault().id,
    val startOffset: Int? = null,
    val endOffset: Int? = null,
) : Serializable {
    /** Signed preview for the 24-hour editor. A nonpositive value requires correction. */
    fun minutes(): Int = durationMinutes(start, end, nextDay)

    /** Returns a field-specific problem for a timed entry, or null when time is valid or unused. */
    fun timeError(): String? = when {
        !timed && !hasDue -> null
        timed && minutes() <= 0 -> "Choose a later end or select Next day."
        timed && minutes() > 1440 -> "An activity can last up to 24 hours."
        else -> zoneError()
    }

    /**
     * Moves a valid block to a snapped start, preserving duration even through midnight.
     * An invalid block recovers with a 90-minute duration. The final stop is 23:45.
     *
     * @param quarter Index of a quarter-hour in the local day, clamped to 0 through 95.
     * @return A new draft. The calendar date stays fixed while the end may change dates.
     */
    fun movedTo(quarter: Int): PlannerDraft {
        val first = quarter.coerceIn(0, 95) * 15
        val last = first + (minutes().takeIf { it in 1..1440 } ?: 90)
        return copy(
            start = LocalTime.MIDNIGHT.plusMinutes(first.toLong()),
            end = LocalTime.MIDNIGHT.plusMinutes(last.toLong()),
            nextDay = last >= 1440,
        )
    }

    /** Materializes only valid, active fields so a task never inherits an activity interval. */
    fun itemOrNull(): PlanItem? {
        if (title.isBlank() || timeError() != null) return null
        return PlanItem(
            id, date, title.trim(), notes.trim(),
            activity = if (timed) ActivitySlot(start, end, nextDay, track) else null,
            due = if (!timed && hasDue) start else null,
            done = done,
            zoneId = zoneId.takeIf { timed || hasDue },
            startOffset = startOffset?.takeIf { (timed || hasDue) && offsets(false).size > 1 },
            endOffset = endOffset?.takeIf { timed && offsets(true).size > 1 },
        )
    }
}

/** Restores every meaningful field when opening an agenda item, including the original start day. */
fun PlanItem.toDraft(deviceZone: ZoneId = ZoneId.systemDefault()): PlannerDraft = PlannerDraft(
    id, date, title, notes, timed = activity != null,
    start = activity?.start ?: due ?: LocalTime.of(9, 0),
    end = activity?.end ?: LocalTime.of(10, 30),
    nextDay = activity?.nextDay == true, hasDue = due != null,
    track = activity?.track ?: Track.Focus, done = done,
    zoneId = zoneId ?: deviceZone.id, startOffset = startOffset, endOffset = endOffset,
)

/**
 * Returns a stable chronological agenda, with carry-over activities first and untimed tasks last.
 * A task appears on its own day only. An interval ending at midnight is excluded from the new day.
 *
 * @receiver Current immutable snapshot shared by the planner views.
 * @param day Local calendar date to display.
 */
fun List<PlanItem>.agenda(day: LocalDate): List<PlanItem> =
    filter { it.date == day || (it.date < day && it.endsAt()?.isAfter(day.atStartOfDay()) == true) }
        .sortedBy { it.startsAt() ?: it.due?.let(it.date::atTime) ?: LocalDateTime.MAX }

/**
 * Visible part of an activity in a single AM or PM window. Time offsets use the same origin
 * as the hands. A Canvas renderer subtracts 90 degrees to place zero at twelve.
 *
 * @property item Original item, shared by every projection and used for hit testing by ID.
 * @property first Inclusive minute offset from the window origin, zero through 719.
 * @property last Exclusive minute offset, at most 720.
 * @property lane Radial index among concurrent activities on the same track.
 * @property lanes Width divisor for this connected group of overlapping intervals.
 */
data class ScheduleArc(
    val item: PlanItem,
    val first: Int,
    val last: Int,
    val lane: Int = 0,
    val lanes: Int = 1,
) {
    /** Clockwise degrees from twelve. Each minute occupies half a degree of the dial. */
    val startDegrees = first / 2f

    /** Positive clockwise sweep. A full half-day occupies 360 degrees. */
    val sweepDegrees = (last - first) / 2f
}

/**
 * Intersects real intervals with a half-open local twelve-hour window. A meeting from
 * 11:45 to 12:15 produces a 7.5 degree arc in each half, both retaining the original ID.
 * An event ending at noon has no afternoon arc. A day with only tasks returns an empty list.
 *
 * Each track is partitioned into connected groups. Within a group, reuse the first lane whose
 * previous interval has ended. Non-overlapping groups regain the entire width of the track.
 *
 * @receiver All current items, or the agenda for [day] including overnight continuations.
 * @param day Window's local date.
 * @param morning True for midnight to noon, false for noon to the next midnight.
 * @return Segments in track and start order, suitable for drawing and pointer lookup.
 */
fun List<PlanItem>.arcs(day: LocalDate, morning: Boolean): List<ScheduleArc> {
    val origin = day.atTime(if (morning) LocalTime.MIDNIGHT else LocalTime.NOON)
    val limit = origin.plusHours(12)
    val segments = mapNotNull { item ->
        val start = maxOf(item.startsAt() ?: return@mapNotNull null, origin)
        val end = minOf(item.endsAt()!!, limit)
        if (start >= end) return@mapNotNull null
        ScheduleArc(item, Duration.between(origin, start).toMinutes().toInt(),
            Duration.between(origin, end).toMinutes().toInt())
    }
    return buildList {
        for (track in Track.entries) {
            val group = mutableListOf<ScheduleArc>()
            val ends = mutableListOf<Int>()
            for (arc in segments.filter { it.item.activity?.track == track }.sortedBy { it.first }) {
                if (ends.all { it <= arc.first }) {
                    addAll(group.map { it.copy(lanes = ends.size) })
                    group.clear()
                    ends.clear()
                }
                val lane = ends.indexOfFirst { it <= arc.first }.let { if (it < 0) ends.size else it }
                if (lane == ends.size) ends.add(arc.last) else ends[lane] = arc.last
                group += arc.copy(lane = lane)
            }
            addAll(group.map { it.copy(lanes = ends.size) })
        }
    }
}
