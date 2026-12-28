package com.nyoike.myday.day

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import com.nyoike.myday.day.model.PlanItem
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nyoike.myday.ui.theme.LightClock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop

/**
 * Shows the week containing [selected] with a separate indicator for [today].
 * Selecting a weekday or swiping a week invokes [chooseDate]. The month button opens [openCalendar].
 * The month and Calendar action wrap as whole labels when the font grows.
 * Using a light-mode gradient for selection keeps white numbers readable in either mode.
 */
@Composable
fun WeekDock(
    selected: LocalDate,
    today: LocalDate,
    chooseDate: (LocalDate) -> Unit,
    openCalendar: () -> Unit,
) {
    val start = selected.minusDays(selected.dayOfWeek.value - 1L)
    Column(
        Modifier.padding(horizontal = 12.dp).widthIn(max = 500.dp).fillMaxWidth()
            .clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp).padding(bottom = 10.dp),
    ) {
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "Open calendar", onClick = openCalendar)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(selected.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Text("Calendar ↑", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Row(Modifier.fillMaxWidth().pointerInput(selected) {
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = {
                    if (abs(drag) > size.width * 0.15f) chooseDate(selected.plusWeeks(if (drag > 0) -1 else 1))
                },
            ) { change, dx ->
                change.consume()
                drag += dx
            }
        }) {
            repeat(7) { index ->
                val date = start.plusDays(index.toLong())
                val active = selected == date
                val text = if (active) Color.White else MaterialTheme.colorScheme.onSurface
                val highlight = if (active) Modifier.background(
                    Brush.linearGradient(LightClock.dial.take(2)),
                ) else Modifier
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).then(highlight)
                        .selectable(active, enabled = date.year in 1..9999, role = Role.Button) { chooseDate(date) }
                        .semantics {
                            contentDescription = date.toString()
                            if (date == today) stateDescription = "Today"
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(date.format(DateTimeFormatter.ofPattern("EEEEE")),
                        fontSize = 12.sp, color = text, fontWeight = FontWeight.Medium)
                    Text(date.dayOfMonth.toString(), fontSize = 16.sp, color = text,
                        fontWeight = FontWeight.Bold)
                    Box(Modifier.size(4.dp).background(if (date == today) text else Color.Transparent,
                        RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

/**
 * Presents the original perspective date carousel. Epoch days provide stable keys even
 * when the calendar is restored after midnight. Only settled pages change the selection.
 * The outgoing panel retains its own Room snapshot during the slide. A later emission
 * for the same date updates the current panel without replaying its entrance.
 *
 * @param state Shared selection and all current records, including crossing intervals.
 * @param dark Theme used to render the agenda's category markers.
 * @param add Opens a blank draft for the chosen date.
 * @param select Expands the chosen record by ID on this page.
 * @param edit Opens the existing item in the same editor as the clock.
 * @param toggle Applies completion to every occurrence of this record.
 * @param selected Initial date or last committed choice from Day.
 * @param chooseDate Pins the date after a swipe settles or a side item is tapped.
 * @param close Returns to the dial without clearing a pinned day.
 * @param today Returns to live date tracking and closes the calendar.
 * @param habitShortcut Opens Habits with the shared selected date and progress indicator.
 * @param businessShortcut Optional navigation button without any private ledger data.
 * @param dailyHabits Check-in cards for the particular date of an agenda page.
 * @param actions Per-plan commands shared with details.
 * @param currentDate Real local date for the independent today marker.
 * @param modifier Layer translation supplied by the parent during the 650 ms transition.
 */
@Composable
fun CalendarPanel(
    state: DayUiState,
    selected: LocalDate,
    dark: Boolean,
    chooseDate: (LocalDate) -> Unit,
    close: () -> Unit,
    today: () -> Unit,
    add: () -> Unit,
    select: (String, LocalDate) -> Unit,
    edit: (PlanItem) -> Unit,
    toggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    actions: PlanActions = PlanActions(),
    currentDate: LocalDate = LocalDate.now(),
    habitShortcut: @Composable () -> Unit = {},
    dailyHabits: @Composable (LocalDate) -> Unit = {},
    businessShortcut: (@Composable () -> Unit)? = null,
) {
    var picking by remember { mutableStateOf(false) }
    // Use the exact civil-date range accepted by Material's picker, including leap days.
    val pivot = -LocalDate.of(1, 1, 1).toEpochDay().toInt()
    val pager = rememberPagerState(initialPage = pivot + selected.toEpochDay().toInt()) {
        pivot + LocalDate.of(9999, 12, 31).toEpochDay().toInt() + 1
    }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val latestChoice by rememberUpdatedState(chooseDate)
    LaunchedEffect(selected) {
        val page = pivot + selected.toEpochDay().toInt()
        if (page != pager.settledPage) pager.scrollToPage(page)
    }
    LaunchedEffect(pager, state.surface) {
        if (state.surface != DaySurface.Calendar) return@LaunchedEffect
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            val date = LocalDate.ofEpochDay((page - pivot).toLong())
            latestChoice(date)
        }
    }
    if (picking) PickDate(selected, { picking = false }, chooseDate)
    Column(
        modifier.fillMaxSize().background(colors.background).safeDrawingPadding().padding(vertical = 20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(selected.format(DateTimeFormatter.ofPattern("MMM yyyy")),
                color = colors.onBackground, fontSize = 24.sp,
                fontWeight = FontWeight.Black, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .testTag("jump-date").clickable(role = Role.Button, onClickLabel = "Choose date") { picking = true }
                    .padding(vertical = 8.dp))
            TextButton(onClick = today) { Text("Today") }
            TextButton(onClick = close) { Text("Done") }
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().height(108.dp)) {
            val width = 68.dp
            HorizontalPager(
                modifier = Modifier.testTag("carousel"), state = pager, pageSize = PageSize.Fixed(width),
                contentPadding = PaddingValues(horizontal = ((maxWidth - width) / 2).coerceAtLeast(0.dp)),
            ) { page ->
                val date = LocalDate.ofEpochDay((page - pivot).toLong())
                val active = page == pager.currentPage
                Column(
                    Modifier.fillMaxSize().graphicsLayer {
                        val offset = (pager.currentPage - page + pager.currentPageOffsetFraction)
                            .coerceIn(-3f, 3f)
                        scaleX = 1f - (abs(offset) * 0.2f).coerceAtMost(0.4f)
                        scaleY = scaleX
                        rotationY = offset * 25f
                        translationY = abs(offset) * 10.dp.toPx()
                        cameraDistance = 12f * density
                        alpha = 1f - (abs(offset) * 0.18f).coerceAtMost(0.45f)
                    }.clip(RoundedCornerShape(24.dp))
                        .background(if (active) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
                        .selectable(active, role = Role.Button) {
                            scope.launch { pager.animateScrollToPage(page) }
                        }.semantics {
                            contentDescription = date.toString()
                            if (date == currentDate) stateDescription = "Today"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(date.format(DateTimeFormatter.ofPattern("EEE")), color = colors.onSurfaceVariant)
                    Text(date.dayOfMonth.toString(), color = colors.onBackground,
                        fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    Box(Modifier.size(5.dp).background(
                        if (date == currentDate) colors.primary else Color.Transparent, RoundedCornerShape(3.dp),
                    ))
                }
            }
        }
        AnimatedContent(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            targetState = selected to state,
            contentKey = { it.first },
            transitionSpec = {
                val direction = if (targetState.first > initialState.first) 1 else -1
                (slideInVertically { direction * it / 4 } + fadeIn(tween(300))) togetherWith
                    (slideOutVertically { -direction * it / 4 } + fadeOut(tween(300)))
            },
            label = "Day agenda",
        ) { (date, snapshot) ->
            AgendaPanel(
                snapshot, date, date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")),
                dark, select, edit, toggle, Modifier.fillMaxSize().blockWhen(date != selected), actions, dailyHabits,
            )
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            habitShortcut()
            businessShortcut?.invoke()
            AddPlanButton(add)
        }
    }
}
