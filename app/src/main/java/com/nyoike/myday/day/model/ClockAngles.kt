package com.nyoike.myday.day.model

import java.time.LocalTime

/**
 * Orientations of the three clock hands for a single wall-clock sample.
 *
 * Angles increase clockwise from twelve in degrees. A renderer rotating an upward
 * pointing hand can use these values directly. No density or screen size is involved.
 *
 * @property hour Short hand, including progress through the current hour.
 * @property minute Long hand, including progress through the current minute.
 * @property second Fine hand, advanced in whole seconds to limit redraws.
 */
data class ClockAngles(val hour: Float, val minute: Float, val second: Float)

/**
 * Projects one time sample onto a twelve-hour dial, independently of the browsed date.
 *
 * Taking the remainder before scaling makes noon and midnight identical. Both slow
 * hands include the elapsed seconds, so the minute hand never jumps a whole division
 * immediately after the seconds hand reaches twelve.
 *
 * @return Clockwise degrees in the range from zero inclusive to 360 exclusive.
 * @receiver Device time in the active local zone. Sub-second precision is discarded.
 */
fun LocalTime.clockAngles(): ClockAngles {
    val seconds = toSecondOfDay() % (12 * 3600)
    return ClockAngles(
        hour = seconds / 120f,
        minute = (seconds % 3600) / 10f,
        second = second * 6f,
    )
}
