package com.nyoike.myday

import com.nyoike.myday.day.model.ClockAngles
import com.nyoike.myday.day.model.clockAngles
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the original clock's replacement geometry on the JVM without a screen or live time. */
class ClockAnglesTest {
    /** Noon and midnight align all three hands while six o'clock separates hour and minute. */
    @Test
    fun cardinalTimesUseTwelveAsZero() {
        val upright = ClockAngles(0f, 0f, 0f)
        assertEquals(upright, LocalTime.MIDNIGHT.clockAngles())
        assertEquals(upright, LocalTime.NOON.clockAngles())
        assertEquals(ClockAngles(180f, 0f, 0f), LocalTime.of(18, 0).clockAngles())
    }

    /** Fractional progress prevents the two slow hands from sticking to whole divisions. */
    @Test
    fun allHandsShareTheSameInstant() {
        assertEquals(ClockAngles(97.75f, 93f, 180f), LocalTime.of(15, 15, 30).clockAngles())
    }

    /** Checks every second of the day, including both wraps and the final second before midnight. */
    @Test
    fun everyAngleIsNormalizedAndRepeatsAfterTwelveHours() {
        for (tick in 0L until 43_200L) {
            val time = LocalTime.ofSecondOfDay(tick)
            val hands = time.clockAngles()
            assertEquals(hands, time.plusHours(12).clockAngles())
            assertTrue(hands.hour >= 0 && hands.hour < 360)
            assertTrue(hands.minute >= 0 && hands.minute < 360)
            assertTrue(hands.second >= 0 && hands.second < 360)
        }
    }
}
