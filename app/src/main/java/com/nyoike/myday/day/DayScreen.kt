package com.nyoike.myday.day

import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.nyoike.myday.day.model.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nyoike.myday.ui.theme.*
import java.time.Clock
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.Instant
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
 * @param clock Injectable instant source shared by hands, labels and real-time highlighting.
 * @param selectedMorning Explicit face, or null to follow local noon and midnight.
 * @param showHands Whether the dial is unobscured. Hidden hands only need minute boundaries.
 * @return A stable state holder. The parent reads only its rounded minute and the
 * foreground canvas reads the full value to avoid recomposing the screen every second.
 */
@Composable
fun rememberLocalTime(clock: Clock = Clock.systemUTC(), showHands: Boolean = true, selectedMorning: Boolean? = null): State<ZonedDateTime> {
    val owner = LocalLifecycleOwner.current
    return produceState(clock.instant().atZone(ZoneId.systemDefault()), owner, clock, showHands, selectedMorning) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                // Re-read the device zone rather than pinning it at Activity creation.
                val sample = clock.instant()
                value = sample.atZone(ZoneId.systemDefault())
                val live = selectedMorning == null || selectedMorning == (value.hour < 12)
                val tick = if (showHands && live) 1000L else 60_000L
                delay(tick - Math.floorMod(sample.toEpochMilli(), tick))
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
 * @param openEditor Starts an item on the selected date and half-day or edits the supplied item.
 * @param select Highlights an item by ID and opens its full text.
 * @param toggle Changes one item's completion on every surface.
 * @param liveMinute Minute-precision instant for distinguishing repeated hours. Null in fixed previews.
 * @param habitShortcut Opens Habits with the shared selected date and progress indicator.
 * @param businessShortcut Optional navigation button without any private ledger data.
 * @param dailyHabits Check-in cards for the particular date of an agenda page.
 * @param actions Row commands shared by details and the animated calendar.
 * @param retry Reopens a failed Room observation. Previews use the default no-op.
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
    openEditor: (LocalDate, Boolean, PlanItem?) -> Unit,
    select: (String, LocalDate) -> Unit,
    toggle: (String) -> Unit,
    retry: () -> Unit = {},
    actions: PlanActions = PlanActions(),
    liveMinute: Instant? = null,
    habitShortcut: @Composable () -> Unit = {},
    dailyHabits: @Composable (LocalDate) -> Unit = {},
    businessShortcut: (@Composable () -> Unit)? = null,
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
    val time = minute.format(timeFormat())
    val add = { openEditor(selected, morning, null) }
    val edit: (PlanItem) -> Unit = { openEditor(it.date, morning, it) }
    val agenda = remember(state.items, selected) { state.items.agenda(selected) }
    val am = remember(agenda, selected) { agenda.arcs(selected, true) }
    val pm = remember(agenda, selected) { agenda.arcs(selected, false) }
    val currentMinute = if (selected == minute.toLocalDate()) minute.hour * 60 + minute.minute else null
    BackHandler(state.surface != DaySurface.Clock) { show(DaySurface.Clock) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        // Avoid collapsing the face when rotated onto a short display or using large text.
        val wide = maxWidth >= 640.dp
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val largeText = fontScale > 1.4f
        val stackShortcut = businessShortcut != null || maxWidth < 380.dp * fontScale
        val contentHeight = maxOf(maxHeight, if (largeText) 1000.dp else if (wide) 660.dp else 720.dp)
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Paper, hypot(size.width, size.height) * reveal, origin)
        }
        if (calendar < 1f) {
            Column(
                Modifier.fillMaxSize().blockWhen(calendarOpen).graphicsLayer {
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
                    Box(control.clickable(role = Role.Button, onClickLabel = "Switch schedule period") { setMorning(!morning) },
                        contentAlignment = Alignment.Center) {
                        Text(if (morning) "AM" else "PM", fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    ThemeToggle(dark, control.onGloballyPositioned {
                        origin = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                    }) { setDark(!dark) }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val inset = if (wide) this.maxWidth * 0.24f else this.maxHeight * 0.26f
                    val displacement = with(androidx.compose.ui.platform.LocalDensity.current) { inset.toPx() }
                    FlippingClock(
                        now, colors, morning, minute.hour < 12, time, details, detailsOpen, wide, displacement,
                        am, pm, currentMinute, state.selectedId, liveMinute,
                        moveDay = { chooseDate(selected.plusDays(it)) },
                        select = { select(it, selected) },
                    ) { show(if (detailsOpen) DaySurface.Clock else DaySurface.Details) }
                    if (details > 0f) {
                        val bounds = if (wide) Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.50f)
                            .fillMaxHeight()
                        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.50f)
                        AgendaPanel(
                            state, selected,
                            if (selected == minute.toLocalDate()) "Today’s flow" else "Day’s flow",
                            dark, select, edit, toggle,
                            bounds.blockWhen(!detailsOpen).graphicsLayer {
                                translationX = size.width * (1f - details)
                                alpha = details.coerceIn(0f, 1f)
                            }, actions, dailyHabits,
                        )
                    }
                }
                if (stackShortcut) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                        habitShortcut()
                        businessShortcut?.invoke()
                    }
                }
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 6.dp).widthIn(max = 540.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f).clearAndSetSemantics { }) {
                        Text("Now", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        Text(time, fontWeight = FontWeight.Black, fontSize = 21.sp,
                            color = MaterialTheme.colorScheme.onBackground)
                    }
                    if (!stackShortcut) habitShortcut()
                    TextButton(onClick = today) { Text("Today") }
                    AddPlanButton(add)
                }
                WeekDock(selected, minute.toLocalDate(), chooseDate) { show(DaySurface.Calendar) }
            }
        }
        if (calendar > 0f) {
            CalendarPanel(
                state, selected, dark, chooseDate, { show(DaySurface.Clock) }, today,
                add, select, edit, toggle,
                Modifier.blockWhen(!calendarOpen).graphicsLayer { translationY = size.height * (1f - calendar) },
                actions, minute.toLocalDate(), habitShortcut, dailyHabits, businessShortcut,
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = state.loadFailed,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
        ) {
            androidx.compose.material3.Snackbar(
                action = { TextButton(onClick = retry) {
                    Text("Retry", color = MaterialTheme.colorScheme.inversePrimary)
                } },
            ) { Text("Couldn’t load plans from this device.") }
        }
    }
}

/**
 * Removes accessibility actions and consumes pointer events on an outgoing surface before
 * its children receive them. The layer can finish drawing without a second user action.
 *
 * @receiver Root of the animated panel or group.
 * @param blocked True once the logical destination no longer accepts interactions.
 */
internal fun Modifier.blockWhen(blocked: Boolean): Modifier =
    if (!blocked) this else clearAndSetSemantics { }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/**
 * Plays the recovered pull, turn and release sequence on each half-day change.
 * A new destination cancels previous jobs and resumes from the current transform.
 * Mirroring the back plane keeps numerals legible past ninety degrees.
 *
 * @param now Live clock state read only by the hands.
 * @param liveMorning Device half-day, compared to the visible side at the 90-degree crossing.
 * @param colors Selected palette.
 * @param morning The schedule period the user wants to see.
 * @param time Accessible minute-precision time, avoiding second-by-second announcements.
 * @param details Fraction of the transition into the reduced dashboard clock.
 * @param compact Whether the details view is the current destination.
 * @param wide Uses a horizontal split when space allows, otherwise stacks the list vertically.
 * @param displacement Distance from the full dial to the details position in pixels.
 * @param am Morning projection. The visible side changes only when the flip passes 90 degrees.
 * @param pm Afternoon projection, also computed from the current list of records.
 * @param currentMinute Real local minute of day, null on other dates.
 * @param liveMinute Real instant for verifying whether an arc is active during a repeated hour.
 * @param selectedId Item highlighted on the dial.
 * @param select Opens the agenda from a tapped gradient arc.
 * @param moveDay Requests the adjacent day after a horizontal swipe. Short or cancelled
 * drags spring home without changing the date. The week dock offers the same dates by tap.
 * @param onClick Toggles the dashboard and full face.
 */
@Composable
private fun FlippingClock(
    now: State<LocalDateTime>, colors: ClockColors, morning: Boolean, liveMorning: Boolean, time: String,
    details: Float, compact: Boolean, wide: Boolean, displacement: Float,
    am: List<ScheduleArc>, pm: List<ScheduleArc>, currentMinute: Int?, selectedId: String?, liveMinute: Instant?,
    moveDay: (Long) -> Unit, select: (String) -> Unit, onClick: () -> Unit,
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
    val front by remember { derivedStateOf { turn.value <= 90f } }
    val visible = if (front) am else pm
    val live = front == liveMorning
    val tap by rememberUpdatedState(onClick)
    val choose by rememberUpdatedState(select)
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
            translationX = size.width * offset * (1f - pull.value) - if (wide) displacement * details else 0f
            rotationY = turn.value
            rotationX = -12f * pull.value
            cameraDistance = 16f * density
            scaleY = (1f - 0.4f * pull.value) * (1f - (if (wide) 0.30f else 0.52f) * details)
            scaleX = if (turn.value > 90f) -scaleY else scaleY
            translationY = if (wide) 0f else -displacement * details
        }.clip(CircleShape).pointerInput(visible, compact) {
            detectTapGestures { point ->
                val id = if (compact) null else visible.hit(
                    point.x / size.width - 0.5f, point.y / size.height - 0.5f,
                )
                if (id == null) tap() else choose(id)
            }
        }.semantics(mergeDescendants = true) {
            role = Role.Button
            stateDescription = if (live) "Live clock" else if (front) "AM schedule only" else "PM schedule only"
            contentDescription = if (compact) "Close details, $time" else "Day details, $time"
            onClick {
                tap()
                true
            }
        },
        compact = compact, arcs = visible, selectedId = selectedId, showHands = live,
        liveMinute = liveMinute,
        currentMinute = currentMinute?.takeIf { (it < 720) == front }?.rem(720),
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
internal fun ThemeToggle(dark: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
