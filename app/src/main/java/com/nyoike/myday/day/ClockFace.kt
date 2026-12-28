package com.nyoike.myday.day

import android.graphics.Paint
import android.graphics.Path as LetterPath
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.nyoike.myday.day.model.clockAngles
import com.nyoike.myday.day.model.ScheduleArc
import com.nyoike.myday.ui.theme.ClockColors
import java.time.LocalDateTime
import androidx.compose.ui.platform.testTag
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Combines a cached clock plate with a separate foreground for moving hands.
 *
 * @param now Live local sample. Only the foreground reads its value during drawing.
 * @param colors The recovered sweep, track and second-hand colors.
 * @param categories Labels from the innermost focus track to the outermost rest track.
 * @param modifier Square constraints and the parent-provided accessible time description.
 * @param arcs Projected intervals for this face. Category labels yield to entries crossing twelve.
 * @param selectedId ID driving selection highlighting across all surfaces.
 * @param currentMinute Minute relative to the current period or null outside the live window.
 * @param liveMinute Instant for resolving activity markers across clock changes. Null in previews.
 * @param showHands Omit the entire foreground, including its hub, on the opposite half-day.
 * @param compact Hides schedule tracks when the details panel needs a small inset clock.
 */
@Composable
fun ClockFace(
    now: State<LocalDateTime>,
    colors: ClockColors,
    categories: List<String>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    arcs: List<ScheduleArc> = emptyList(),
    selectedId: String? = null,
    currentMinute: Int? = null,
    liveMinute: java.time.Instant? = null,
    showHands: Boolean = true,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val proportion = if (compact) 0.415f else 0.335f
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().drawWithCache {
            val diameter = size.minDimension
            val face = diameter * proportion
            val gradient = Brush.sweepGradient(colors.dial, center = Offset(size.width / 2, size.height / 2))
            val guide = PathEffect.dashPathEffect(floatArrayOf(diameter * 0.009f, diameter * 0.009f))
            val numbers = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                textSize = face * if (compact) 0.19f else 0.145f
                color = ink.toArgb()
            }
            val labels = Paint(numbers).apply {
                textSize = diameter * 0.025f
                letterSpacing = 0.10f
                color = secondary.toArgb()
            }
            val paths = categories.indices.map { index ->
                val radius = diameter * trackRadius(index)
                val x = size.width / 2f
                val y = size.height / 2f
                LetterPath().apply { addArc(x-radius, y-radius, x+radius, y+radius, 180f, 180f) }
            }
            onDrawBehind {
                if (!compact) {
                    // Schedule quarters use 48 divisions per half-day. Keep the inner 60 minute
                    // ticks independent and leave a gap around the curved category captions.
                    for (quarter in 0 until 48) {
                        val unit = direction(quarter * 7.5f)
                        drawLine(
                            secondary, center + unit * (diameter * 0.35f),
                            center + unit * (diameter * if (quarter in 4..44) 0.489f else 0.36f), diameter * 0.0025f,
                            pathEffect = guide, alpha = if (quarter % 4 == 0) 0.48f else 0.18f,
                        )
                    }
                    categories.forEachIndexed { index, title ->
                        val radius = diameter * trackRadius(index)
                        drawCircle(secondary.copy(alpha = 0.11f - index * 0.025f),
                            radius, style = Stroke(diameter * BAND))
                        if (arcs.any { it.item.activity?.track?.ordinal == index &&
                                (it.first < 58 || it.last > 662) }) return@forEachIndexed
                        // A short color key labels the track without implying a scheduled interval.
                        val angle = labels.measureText(title) / (2f * radius) + 0.055f
                        drawCircle(colors.tracks[index][1], diameter * 0.008f,
                            center + Offset(-sin(angle), -cos(angle)) * radius)
                        drawContext.canvas.nativeCanvas.drawTextOnPath(
                            title, paths[index], 0f, -(labels.ascent() + labels.descent()) / 2, labels,
                        )
                    }
                }
                drawCircle(gradient, face, style = Stroke(face * 0.011f))
                for (tick in 0 until 60) {
                    val major = tick % 5 == 0
                    val unit = direction(tick * 6f)
                    drawLine(
                        gradient, center + unit * (face * if (major) 0.91f else 0.956f),
                        center + unit * (face * 0.983f),
                        strokeWidth = face * if (major) 0.018f else 0.009f,
                        cap = StrokeCap.Round, alpha = if (major) 1f else 0.62f,
                    )
                    if (major) {
                        val point = center + unit * (face * 0.79f)
                        drawContext.canvas.nativeCanvas.drawText(
                            (if (tick == 0) 12 else tick / 5).toString(), point.x,
                            point.y - (numbers.ascent() + numbers.descent()) / 2, numbers,
                        )
                    }
                }
            }
        }) { }
        ScheduleTracks(arcs, selectedId, currentMinute, colors, compact, liveMinute)
        if (showHands) Canvas(Modifier.fillMaxSize().testTag("live-hands")) {
            val angles = now.value.toLocalTime().clockAngles()
            val radius = size.minDimension * proportion
            drawHands(radius, angles.hour, angles.minute, angles.second, ink, colors)
        }
    }
}

/**
 * Maps clockwise [degrees] from twelve into a unit vector in downward-positive canvas space.
 * The returned direction can be scaled by any radius without coupling geometry to pixels.
 */
internal fun direction(degrees: Float): Offset {
    val radians = degrees * PI / 180.0
    return Offset(sin(radians).toFloat(), -cos(radians).toFloat())
}

/**
 * Draws the tapered hour blade, slender minute baton, counterbalanced seconds needle and cap.
 *
 * @param radius Distance to the dial rim in pixels. All tips have clearance for their strokes.
 * @param hour Hour rotation including fractional progress, clockwise from twelve.
 * @param minute Minute rotation including progress from seconds.
 * @param second Needle rotation, advanced once per second.
 * @param ink Foreground shared by the numerals and broad hour hand.
 * @param colors Theme accents used for the minute and second hands.
 * @receiver Foreground drawing surface centred on the same pivot as the cached face.
 */
private fun DrawScope.drawHands(
    radius: Float, hour: Float, minute: Float, second: Float, ink: Color, colors: ClockColors,
) {
    rotate(hour) {
        val blade = Path().apply {
            moveTo(center.x - radius * 0.042f, center.y)
            lineTo(center.x - radius * 0.026f, center.y - radius * 0.42f)
            lineTo(center.x, center.y - radius * 0.52f)
            lineTo(center.x + radius * 0.026f, center.y - radius * 0.42f)
            lineTo(center.x + radius * 0.042f, center.y)
            close()
        }
        drawPath(blade, ink)
    }
    drawLine(colors.tracks.first()[1], center, center + direction(minute) * (radius * 0.67f),
        radius * 0.031f, StrokeCap.Round)
    val vector = direction(second) * radius
    val tail = center - vector * 0.17f
    drawLine(colors.indicator, tail, center + vector * 0.89f,
        (radius * 0.012f).coerceAtLeast(1.dp.toPx()), StrokeCap.Round)
    drawCircle(colors.indicator, radius * 0.028f, tail)
    drawCircle(ink, radius * 0.059f)
    drawCircle(colors.indicator, radius * 0.029f)
}
