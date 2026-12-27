package com.nyoike.myday.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** Warm paper background at the end of the reference's light reveal. */
val Paper = Color(0xFFF4EFE6)

/** Near-black background exposed as the light reveal retracts. */
val Ink = Color(0xFF0F0F11)

/**
 * The clock's original four gradient families, shared by the dial and schedule.
 *
 * @property dial Sweep through the primary colors, returning to the start without a seam.
 * @property tracks Gradients ordered from the inner focus track to the outer rest track.
 * @property indicator Fine seconds hand and pivot highlight. Time text uses the surface ink.
 */
data class ClockColors(
    val dial: List<Color>,
    val tracks: List<List<Color>>,
    val indicator: Color,
)

/** Blue, violet and red gradients on paper, matching the recovered light clock. */
val LightClock = ClockColors(
    dial = listOf(Color(0xFF1A47FF), Color(0xFF8A2BE2), Color(0xFFD90429), Color(0xFF1A47FF)),
    tracks = listOf(
        listOf(Color(0xFF3C096C), Color(0xFF9D4EDD), Color(0xFF48CAE4)),
        listOf(Color(0xFFF4A261), Color(0xFFE76F51), Color(0xFFE5383B)),
        listOf(Color(0xFF2A9D8F), Color(0xFF0077B6), Color(0xFF03045E)),
    ),
    indicator = Color(0xFFEF476F),
)

/** Cyan, violet and pink gradients from the recovered dark clock. */
val DarkClock = ClockColors(
    dial = listOf(Color(0xFF00F0FF), Color(0xFF7000FF), Color(0xFFFF007F), Color(0xFF00F0FF)),
    tracks = listOf(
        listOf(Color(0xFF5A189A), Color(0xFFE0AAFF), Color(0xFF00F0FF)),
        listOf(Color(0xFFFFD166), Color(0xFFF4A261), Color(0xFFEF476F)),
        listOf(Color(0xFF00FF87), Color(0xFF00B8FF), Color(0xFF7000FF)),
    ),
    indicator = Color(0xFF00F0FF),
)

/**
 * Blends corresponding stops in the two reference palettes with the circular reveal.
 * Both families have identical track order. Reversing the toggle mid-transition therefore
 * continues from the visible colors. Stationary endpoints reuse their prebuilt palettes.
 *
 * @param daylight Normalized reveal progress, from midnight black (0) to paper (1).
 * @return The colors to use for the dial, its tracks and the second hand in this frame.
 */
fun clockPalette(daylight: Float): ClockColors = when {
    daylight <= 0f -> DarkClock
    daylight >= 1f -> LightClock
    else -> ClockColors(
        dial = DarkClock.dial.zip(LightClock.dial) { a, b -> lerp(a, b, daylight) },
        tracks = DarkClock.tracks.zip(LightClock.tracks) { dark, light ->
            dark.zip(light) { a, b -> lerp(a, b, daylight) }
        },
        indicator = lerp(DarkClock.indicator, LightClock.indicator, daylight),
    )
}
