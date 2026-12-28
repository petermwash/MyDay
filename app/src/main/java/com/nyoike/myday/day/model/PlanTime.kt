package com.nyoike.myday.day.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Local boundary before resolving zone rules. Midnight on the following date is explicit. */
private fun PlannerDraft.boundary(atEnd: Boolean): LocalDateTime =
    if (atEnd) date.plusDays(if (nextDay) 1 else 0).atTime(end) else date.atTime(start)

/**
 * Returns valid UTC offsets in occurrence order. A local gap yields no offsets. A repeated
 * minute yields two. Calling at the end uses the entry's next-day flag, including across
 * an offset change at midnight.
 */
fun PlannerDraft.offsets(atEnd: Boolean): List<ZoneOffset> =
    ZoneId.of(zoneId).rules.getValidOffsets(boundary(atEnd))

/** Resolves an unambiguous or explicitly chosen offset. Never normalize through a missing hour. */
private fun PlannerDraft.instant(atEnd: Boolean): Instant? {
    val valid = offsets(atEnd)
    val choice = if (atEnd) endOffset else startOffset
    val offset = valid.singleOrNull() ?: valid.find { it.totalSeconds == choice } ?: return null
    return boundary(atEnd).toInstant(offset)
}

/** Checks each active boundary and rejects an end preceding the selected occurrence of the start. */
internal fun PlannerDraft.zoneError(): String? {
    for (atEnd in listOf(false, true)) {
        if (atEnd && !timed) break
        val name = if (atEnd) "End" else if (timed) "Start" else "Due"
        if (offsets(atEnd).isEmpty()) return "$name time doesn’t exist in $zoneId. Choose another time."
        if (instant(atEnd) == null) return "Choose which $name time in $zoneId."
    }
    if (timed && instant(true)!! <= instant(false)!!) return "Choose an end after the selected start."
    return null
}

/** Actual elapsed minutes across offset changes, or null for invalid and untimed intervals. */
internal fun PlannerDraft.elapsedMinutes(): Long? {
    if (!timed) return null
    val start = instant(false) ?: return null
    val end = instant(true) ?: return null
    return Duration.between(start, end).toMinutes().takeIf { it > 0 }
}

/**
 * Maps a stored activity boundary to an instant for overlap checks and the live marker.
 * Older rows without an occurrence use the earlier offset until edited. The editor always
 * asks before saving an ambiguous time. Display and arc geometry retain local minutes.
 */
internal fun PlanItem.boundaryInstant(atEnd: Boolean): Instant {
    val local = requireNotNull(if (atEnd) endsAt() else startsAt())
    val choice = if (atEnd) endOffset else startOffset
    val zone = ZoneId.of(requireNotNull(zoneId))
    return java.time.ZonedDateTime.ofLocal(local, zone, choice?.let(ZoneOffset::ofTotalSeconds)).toInstant()
}
