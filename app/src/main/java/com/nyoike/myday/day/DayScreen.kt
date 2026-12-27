package com.nyoike.myday.day

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nyoike.myday.ui.theme.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Samples wall time at second boundaries while the host is visible. A new sample on
 * resume picks up time-zone changes and clock corrections without replaying missed ticks.
 *
 * @return A stable state holder. The parent reads only its rounded minute and the
 * foreground canvas reads the full value to avoid recomposing the screen every second.
 */
@Composable
fun rememberLocalTime(): State<LocalDateTime> {
    val owner = LocalLifecycleOwner.current
    return produceState(LocalDateTime.now(), owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                value = LocalDateTime.now()
                delay(1000L - System.currentTimeMillis() % 1000L)
            }
        }
    }
}

/**
 * Renders the Day destination from one immutable selection and a live device clock.
 *
 * @param state Pinned or following selection supplied by the Day ViewModel.
 * @param dark Resolved theme after applying the device fallback.
 * @param now Device-local time. Previews and tests can supply a frozen value.
 * @param show Requests one surface. Back returns from either panel to the clock.
 * @param chooseDate Pins a day without changing the device clock.
 * @param today Clears the day and half-day overrides.
 * @param setDark Receives the next theme when the user presses the sun or moon.
 * @param setMorning Receives the destination of the AM/PM flip.
 */
@Composable
fun DayScreen(
    state: DayUiState,
    dark: Boolean,
    now: State<LocalDateTime>,
    show: (DaySurface) -> Unit,
    chooseDate: (LocalDate) -> Unit,
    today: () -> Unit,
    setDark: (Boolean) -> Unit,
    setMorning: (Boolean) -> Unit,
) {
    val minute by remember(now) { derivedStateOf { now.value.truncatedTo(ChronoUnit.MINUTES) } }
    val selected = state.displayedDate(minute)
    val morning = state.showsMorning(minute)
    val reveal by animateFloatAsState(if (dark) 0f else 1f, tween(800), label = "Daylight")
    val colors = clockPalette(reveal)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val clockStyle = remember(colors) { Brush.linearGradient(colors.dial.take(2)) }
    val calendarOpen = state.surface == DaySurface.Calendar
    val detailsOpen = state.surface == DaySurface.Details
    val calendar by animateFloatAsState(
        if (calendarOpen) 1f else 0f, tween(650, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "Calendar slide",
    )
    val details by animateFloatAsState(
        if (detailsOpen) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = 90f),
        label = "Dashboard",
    )
    val pattern = if (LocalInspectionMode.current || DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    val time = minute.format(DateTimeFormatter.ofPattern(pattern))
    BackHandler(state.surface != DaySurface.Clock) { show(DaySurface.Clock) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        // Avoid collapsing the face when rotated onto a short display or using large text.
        val contentHeight = maxOf(maxHeight, 640.dp)
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Paper, hypot(size.width, size.height) * reveal, origin)
        }
        if (calendar < 1f) {
            Column(
                Modifier.fillMaxSize().graphicsLayer {
                    translationY = -size.height * calendar
                    scaleX = 1f - calendar * 0.05f
                    scaleY = scaleX
                    alpha = 1f - calendar * 0.3f
                }.verticalScroll(rememberScrollState()).height(contentHeight)
                    .safeDrawingPadding().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            selected.format(DateTimeFormatter.ofPattern("EEEE")),
                            style = MaterialTheme.typography.headlineMedium.copy(brush = clockStyle),
                            fontWeight = FontWeight.Black,
                        )
                        Text(selected.format(DateTimeFormatter.ofPattern("d MMMM yyyy")),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                    val background = MaterialTheme.colorScheme.surface
                    val control = Modifier.size(48.dp).clip(CircleShape).background(background)
                    Box(control.clickable(role = Role.Button) { setMorning(!morning) },
                        contentAlignment = Alignment.Center) {
                        Text(if (morning) "AM" else "PM", fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    ThemeToggle(dark, control.onGloballyPositioned {
                        origin = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                    }) { setDark(!dark) }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    FlippingClock(now, colors, morning, time, details, detailsOpen,
                        moveDay = { chooseDate(selected.plusDays(it)) }) {
                        show(if (detailsOpen) DaySurface.Clock else DaySurface.Details)
                    }
                    if (details > 0f) {
                        Column(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.44f)
                                .graphicsLayer {
                                    translationX = size.width * (1f - details)
                                    alpha = details.coerceIn(0f, 1f)
                                }.padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(if (selected == minute.toLocalDate()) "Today’s flow" else "Day’s flow",
                                fontWeight = FontWeight.Black, fontSize = 24.sp,
                                color = MaterialTheme.colorScheme.onBackground)
                            Spacer(Modifier.height(12.dp))
                            Text("No activities scheduled", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(time, fontWeight = FontWeight.Bold, fontSize = 26.sp,
                    color = MaterialTheme.colorScheme.onBackground)
                Text(if (state.date == null && state.morning == null) "Now" else "Return to today",
                    Modifier.clip(CircleShape).clickable(onClick = today).padding(14.dp),
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                WeekDock(selected, minute.toLocalDate(), chooseDate) { show(DaySurface.Calendar) }
            }
        }
        if (calendar > 0f) {
            CalendarPanel(
                selected, chooseDate, { show(DaySurface.Clock) }, today,
                Modifier.graphicsLayer { translationY = size.height * (1f - calendar) },
            )
        }
    }
}

/**
 * Plays the recovered pull, turn and release sequence on each half-day change.
 * A new destination cancels previous jobs and resumes from the current transform.
 * Mirroring the back plane keeps numerals legible past ninety degrees.
 *
 * @param now Live clock state read only by the hands.
 * @param colors Selected palette.
 * @param morning The schedule period the user wants to see.
 * @param time Accessible minute-precision time, avoiding second-by-second announcements.
 * @param details Fraction of the transition into the reduced dashboard clock.
 * @param compact Whether the details view is the current destination.
 * @param moveDay Requests the adjacent day after a horizontal swipe. Short or cancelled
 * drags spring home without changing the date. The week dock offers the same dates by tap.
 * @param onClick Toggles the dashboard and full face.
 */
@Composable
private fun FlippingClock(
    now: State<LocalDateTime>, colors: ClockColors, morning: Boolean, time: String,
    details: Float, compact: Boolean, moveDay: (Long) -> Unit, onClick: () -> Unit,
) {
    val latestMove by rememberUpdatedState(moveDay)
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val offset by animateFloatAsState(
        drag, if (dragging) snap() else spring(0.85f, 90f), label = "Clock return",
    )
    val turn = remember { Animatable(if (morning) 0f else 180f) }
    val pull = remember { Animatable(0f) }
    LaunchedEffect(morning) {
        val target = if (morning) 0f else 180f
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            turn.snapTo(target)
            pull.snapTo(0f)
        } else if (turn.value != target || pull.value != 0f) {
            launch {
                pull.animateTo(1f, tween(400, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
                delay(50)
                pull.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 120f))
            }
            delay(150)
            turn.animateTo(target, spring(dampingRatio = 0.55f, stiffness = 90f))
        }
    }
    ClockFace(
        now, colors, listOf("FOCUS", "COLLABORATION", "REST"),
        Modifier.aspectRatio(1f).pointerInput(compact) {
            if (!compact) detectHorizontalDragGestures(
                onDragStart = { dragging = true },
                onDragCancel = {
                    dragging = false
                    drag = 0f
                },
                onDragEnd = {
                    if (drag <= -0.18f) latestMove(1)
                    if (drag >= 0.18f) latestMove(-1)
                    dragging = false
                    drag = 0f
                },
            ) { change, dx ->
                change.consume()
                drag = (drag + dx / size.width).coerceIn(-0.42f, 0.42f)
            }
        }.graphicsLayer {
            translationX = size.width * offset * (1f - pull.value)
            rotationY = turn.value
            rotationX = -12f * pull.value
            cameraDistance = 16f * density
            scaleY = (1f - 0.4f * pull.value) * (1f - 0.52f * details)
            scaleX = if (turn.value > 90f) -scaleY else scaleY
            translationY = -size.height * 0.23f * details
        }.clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (compact) "Close details, $time" else "Day details, $time" },
        compact = compact,
    )
}

/**
 * Morphs the original crescent cutout into eight rotating sun rays on the dark surface.
 *
 * @param dark Current appearance, used to name the opposite action for screen readers.
 * @param modifier Circle dimensions, background and measured reveal origin.
 * @param onClick Requests a theme change without retaining an activity reference.
 */
@Composable
private fun ThemeToggle(dark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fraction by animateFloatAsState(if (dark) 1f else 0f, spring(0.55f, 200f), label = "Sun")
    val foreground = if (dark) androidx.compose.ui.graphics.Color(0xFFFFB703) else Ink
    val surface = MaterialTheme.colorScheme.surface
    Canvas(modifier.clickable(role = Role.Button, onClick = onClick).semantics {
        contentDescription = if (dark) "Use light theme" else "Use dark theme"
    }.padding(9.dp)) {
        val progress = fraction.coerceIn(0f, 1f)
        val radius = size.width * (0.33f - progress * 0.1f)
        rotate(-135f * fraction) {
            if (progress > 0f) repeat(8) { index ->
                rotate(45f * index) {
                    drawLine(foreground.copy(alpha = progress),
                        center - Offset(0f, radius + 3.dp.toPx()),
                        center - Offset(0f, radius + (3 + 4 * progress).dp.toPx()),
                        2.dp.toPx(), StrokeCap.Round)
                }
            }
            drawCircle(foreground, radius)
            drawCircle(surface, radius * 0.95f * (1f - progress),
                center - Offset(radius * 0.35f, radius * 0.45f))
        }
    }
}

/** Freezes a morning sample so the light clock can be reviewed without waiting for a time tick. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun LightClockPreview() {
    ClockPreview(false)
}

/** Renders the same sample in charcoal for direct comparison of dial and control contrast. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun DarkClockPreview() {
    ClockPreview(true)
}

/** Supplies a stable preview selection and inert actions for the requested [dark] appearance. */
@Composable
private fun ClockPreview(dark: Boolean) {
    val now = remember { mutableStateOf(LocalDateTime.of(2026, 12, 28, 10, 9, 34)) }
    MyDayTheme(dark) { DayScreen(DayUiState(), dark, now, {}, {}, {}, {}, {}) }
}
