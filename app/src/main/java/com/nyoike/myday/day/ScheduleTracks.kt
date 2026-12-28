package com.nyoike.myday.day

import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nyoike.myday.day.model.ScheduleArc
import com.nyoike.myday.day.model.boundaryInstant
import com.nyoike.myday.ui.theme.ClockColors
import kotlin.math.*

/** Width of each track relative to the square clock. Adjacent tracks have a visible gutter. */
internal const val BAND = 0.041f

/** Maps a zero-based category [index] to its radial centre in units of clock diameter. */
internal fun trackRadius(index: Int): Float = 0.372f + index * 0.048f

/** Centres each overlapping segment in its own equal-width lane within the category band. */
private fun ScheduleArc.radius(): Float =
    trackRadius(item.activity!!.track.ordinal) + BAND * ((lane + 0.5f) / lanes - 0.5f)

/**
 * Resolves taps against exactly the geometry used to draw the gradient bands. The nearest
 * lane wins within one track. In a narrow arc, a small angular allowance eases targeting.
 * The agenda remains the full-size alternative for short or densely packed activities.
 *
 * @receiver Segments currently on the visible side of the flip.
 * @param x Horizontal displacement from the centre in units of diameter.
 * @param y Downward displacement in the same units.
 * @return A stable item ID, or null for the dial, empty bands and spaces outside the face.
 */
internal fun List<ScheduleArc>.hit(x: Float, y: Float): String? {
    val distance = hypot(x, y)
    val angle = ((atan2(x.toDouble(), -y.toDouble()) * 180 / PI + 360) % 360).toFloat()
    val near = filter { abs(it.radius() - distance) <= BAND * 0.55f / it.lanes }
    return (near.firstOrNull { angle >= it.startDegrees && angle < it.startDegrees + it.sweepDegrees }
        ?: near.firstOrNull { abs(angle - it.startDegrees - it.sweepDegrees / 2) <= 2f })?.item?.id
}

/**
 * Paints independently of the moving hands. Only the selected and current intervals are
 * emphasized. Losing a selection retains the last arc until the 500 ms fade finishes.
 * When a new card is selected, the outline interpolates its start, sweep and radius.
 *
 * @param arcs Intersections with the date and period currently facing the viewer.
 * @param selectedId Identity highlighted by a save, card selection or direct arc tap.
 * @param currentMinute Minute within the actual visible half-day, null while browsing another one.
 * @param colors Palette interpolated by the theme reveal.
 * @param liveMinute Checks the actual instant as well as the local minute for repeated times.
 * @param compact Whether to show only the active outline around the inset details clock.
 */
@Composable
internal fun ScheduleTracks(
    arcs: List<ScheduleArc>,
    selectedId: String?,
    currentMinute: Int?,
    colors: ClockColors,
    compact: Boolean,
    liveMinute: java.time.Instant?,
) {
    val activeIds = remember(arcs, currentMinute, liveMinute) {
        arcs.filter { arc ->
            currentMinute != null && currentMinute in arc.first until arc.last && !arc.item.done &&
                (liveMinute == null || arc.item.zoneId == null ||
                    (liveMinute >= arc.item.boundaryInstant(false) && liveMinute < arc.item.boundaryInstant(true)))
        }.mapTo(mutableSetOf()) { it.item.id }
    }
    val selected = arcs.find { it.item.id == selectedId }
    var previous by remember { mutableStateOf<ScheduleArc?>(null) }
    SideEffect { if (selected != null) previous = selected }
    val target = selected ?: previous
    val emphasis by animateFloatAsState(if (selected == null) 0f else 1f, tween(500),
        finishedListener = { if (it == 0f) previous = null }, label = "Selection fade")
    val start by animateFloatAsState(target?.startDegrees ?: 0f, tween(500), label = "Arc start")
    val sweep by animateFloatAsState(target?.sweepDegrees ?: 0f, tween(500), label = "Arc sweep")
    val radius by animateFloatAsState(if (compact) 0.455f else target?.radius() ?: 0.335f,
        tween(500), label = "Arc radius")
    val summary = remember(arcs) {
        arcs.joinToString { "${it.item.activity!!.track.name}, ${it.item.title}" }
    }
    Canvas(Modifier.fillMaxSize().testTag("schedule").semantics {
        if (!compact && summary.isNotEmpty()) contentDescription = summary
    }) {
        val diameter = size.minDimension
        if (diameter <= 0f) return@Canvas
        if (!compact) for (arc in arcs) {
            val active = arc.item.id == selectedId
            val current = arc.item.id in activeIds
            val track = arc.item.activity!!.track
            val r = diameter * arc.radius()
            val width = diameter * BAND * 0.91f / arc.lanes
            val angle = arc.startDegrees - 90f
            val span = arc.sweepDegrees
            val offset = center - Offset(r, r)
            val box = Size(2 * r, 2 * r)
            val gradient = colors.tracks[track.ordinal]
            val brush = if (span >= 355f) Brush.sweepGradient(gradient + gradient.first(), center)
            else Brush.linearGradient(
                gradient, center + direction(arc.startDegrees) * r,
                center + direction(arc.startDegrees + span) * r,
            )
            val opacity = when {
                arc.item.done -> 0.42f
                active || current -> 1f
                else -> 1f - emphasis * 0.55f
            }
            // Inset rounded ends within the actual interval. Short entries remain thin wedges.
            val cap = (width / r * 180f / PI).toFloat()
            val round = span > cap * 1.5f && span < 360f
            val inset = if (round) cap * 0.5f else 0f
            drawArc(brush, angle + inset, span - 2 * inset, false, offset, box,
                alpha = opacity, style = Stroke(width, cap = if (round) StrokeCap.Round else StrokeCap.Butt))
            if (current) {
                drawCircle(colors.indicator, width * 0.29f, center + direction(currentMinute!! / 2f) * r)
            }
            if (arc.lanes == 1 && !arc.item.done && width / density >= 12f && !current) {
                val title = arc.item.title.uppercase()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = width * 0.68f
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                    color = Color.White.copy(alpha = opacity).toArgb()
                }
                if (paint.measureText(title) + 2 * width < span * PI / 180 * r) {
                    val flip = angle + span / 2 in 0f..180f
                    val curve = Path().apply {
                        addArc(offset.x, offset.y, center.x + r, center.y + r,
                            if (flip) angle + span else angle, if (flip) -span else span)
                    }
                    // A narrow contrasting edge keeps curved text legible over bright gradient stops.
                    paint.setShadowLayer(width * 0.13f, 0f, 0f, android.graphics.Color.BLACK)
                    drawContext.canvas.nativeCanvas.drawTextOnPath(
                        title, curve, 0f, -(paint.ascent() + paint.descent()) / 2, paint,
                    )
                }
            }
        }
        if (target != null && emphasis > 0f) {
            val r = radius * diameter
            val width = diameter * if (compact) 0.026f else BAND / target.lanes + 0.008f
            val origin = center - Offset(r, r)
            val box = Size(r * 2, r * 2)
            val ink = colors.dial.first()
            if (compact) {
                drawArc(ink, start - 90, sweep, false, origin, box, alpha = emphasis,
                    style = Stroke(width, cap = StrokeCap.Round))
            } else {
                for (edge in listOf(-1, 1)) {
                    val line = r + edge * width / 2
                    drawArc(ink, start - 90, sweep, false, center - Offset(line, line),
                        Size(line * 2, line * 2), alpha = emphasis,
                        style = Stroke(diameter * 0.004f, cap = StrokeCap.Round))
                }
            }
        }
    }
}
