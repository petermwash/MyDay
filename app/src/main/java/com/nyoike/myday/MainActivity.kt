package com.nyoike.myday

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.nyoike.myday.access.*
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nyoike.myday.business.*
import com.nyoike.myday.business.data.AndroidLedgerFiles
import com.nyoike.myday.day.DayNoticeBar
import com.nyoike.myday.day.DayScreen
import com.nyoike.myday.day.DaySurface
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.DeletePlanDialog
import com.nyoike.myday.day.PlanActions
import com.nyoike.myday.day.PlannerEditor
import com.nyoike.myday.day.PlannerEditorViewModel
import com.nyoike.myday.day.blockWhen
import com.nyoike.myday.day.rememberLocalTime
import com.nyoike.myday.habits.*
import com.nyoike.myday.ui.theme.MyDayTheme

/**
 * My Day's Android entry point. The Day controller owns the selected date and the
 * tracker owns its destination and history ID. Both receive one device-day boundary.
 * Compose retains outgoing surfaces only for the slide and immediately blocks their input.
 */
class MainActivity : ComponentActivity() {
    /** Top-level surfaces share one animated transition and never share money or date state. */
    private enum class Destination {
        /** Personal clock and calendar. */
        Day,
        /** Tracker with the same personal date. */
        Habits,
        /** Independent local ledger with no visible totals on the personal screen. */
        Business,
    }

    /**
     * Supplies Activity-scoped ViewModels with the process repositories and distinct
     * saved-state handles. Factory initialization never opens SQLite on the main thread.
     */
    private val factory by lazy {
        val app = application as MyDayApplication
        val planner = app.planner
        viewModelFactory {
            initializer { DayViewModel(createSavedStateHandle(), planner, appearance = app.appearance) }
            initializer { PlannerEditorViewModel(createSavedStateHandle(), planner) }
            initializer { HabitsViewModel(createSavedStateHandle(), app.habits) }
            initializer {
                BusinessViewModel(createSavedStateHandle(), app.business, AndroidLedgerFiles(app.contentResolver))
            }
        }
    }

    /** Reuses one Day controller across rotations and restores its small saved-state keys. */
    private val day by viewModels<DayViewModel> { factory }

    /** One observer and command owner shared by the due cards and the full tracker. */
    private val habits by viewModels<HabitsViewModel> { factory }

    /** Keeps the business date, linked entries and file review separate from the personal planner. */
    private val business by viewModels<BusinessViewModel> { factory }

    /** Separates unfinished fields and discard confirmation from the committed database rows. */
    private val editor by viewModels<PlannerEditorViewModel> { factory }

    /** The grant lives only in this Activity's retained ViewModel, never in a saved-state bundle. */
    private val access by viewModels<AccessViewModel>()

    /** System prompt for this Activity instance, bound before Android starts dispatching results. */
    private lateinit var verifier: DeviceAuthenticator

    /** Public and private content share a host. Disposing it on pause also dismisses private Dialog windows. */
    private lateinit var root: ComposeView

    /** File pickers outlive the private UI and resume their selected action only inside [PrivateApp]. */
    private val documents = BusinessDocuments(this)

    /**
     * Apply the branded starting theme before Android creates the window. Block screenshots,
     * recording and recent-task previews before any private content can be composed.
     * @param savedInstanceState Android navigation state. It can never restore an unlock.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        val initial = if (access.state == Access.Credential) Challenge.Credential else Challenge.Biometric
        verifier = (application as MyDayApplication).authenticator(this, initial) { challenge, outcome ->
            access.result(challenge, outcome, verifier)
        }
        root = ComposeView(this)
        setContentView(root)
        root.setContent { ProtectedRoot() }
    }

    /** Start verification only when a foreground window exists. Cancelled requests wait for an explicit tap. */
    override fun onResume() {
        super.onResume()
        access.resume(verifier)
    }

    /**
     * Remove the private content synchronously before leaving the foreground. A stopped
     * Compose frame clock cannot delay concealment. ViewModels still own unfinished drafts.
     */
    override fun onPause() {
        val wasVisible = access.visible
        access.pause()
        if (wasVisible) {
            root.disposeComposition()
            root.setContent { ProtectedRoot() }
        }
        super.onPause()
    }

    /** A prompt abandoned by backgrounding cannot supply a later grant to an unrelated launch. */
    override fun onStop() {
        access.stop(isChangingConfigurations)
        super.onStop()
    }

    /** Android owns enrollment. Returning here still requires a successful verification. */
    private fun openSecuritySettings() {
        try {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            access.settingsUnavailable()
        } catch (_: SecurityException) {
            access.settingsUnavailable()
        }
    }

    /** The lock surface receives no planner state, account information or data-bearing callbacks. */
    @Composable
    private fun ProtectedRoot() {
        if (access.visible) {
            PrivateApp()
        } else {
            MyDayTheme {
                UnlockScreen(access.state, { access.request(verifier, it) }, ::openSecuritySettings)
            }
        }
    }

    /** Initialize the feature controllers only after authentication and preserve the existing transitions. */
    @Composable
    private fun PrivateApp() {
        LaunchedEffect(Unit) { documents.consume(business) }
        val state by day.uiState.collectAsStateWithLifecycle()
        val session by editor.uiState.collectAsStateWithLifecycle()
        val nearby by editor.nearby.collectAsStateWithLifecycle()
        val tracker by habits.uiState.collectAsStateWithLifecycle()
        val finances by business.uiState.collectAsStateWithLifecycle()
        val destination = when {
            finances.open -> Destination.Business
            tracker.open -> Destination.Habits
            else -> Destination.Day
        }
        val sample = rememberLocalTime(
            selectedMorning = state.morning,
            showHands = destination == Destination.Day && tracker.adjustment == null &&
                state.surface != DaySurface.Calendar && session == null && state.deleting == null,
        )
        val now = remember(sample) { derivedStateOf { sample.value.toLocalDateTime() } }
        val liveMinute by remember(sample) {
            derivedStateOf { sample.value.toInstant().truncatedTo(java.time.temporal.ChronoUnit.MINUTES) }
        }
        val today by remember(now) { derivedStateOf { now.value.toLocalDate() } }
        LaunchedEffect(liveMinute) { business.tick(liveMinute) }
        LaunchedEffect(today) {
            day.updateToday(today)
            habits.updateToday(today)
        }
        val selected = state.date ?: today
        val dark = state.dark ?: isSystemInDarkTheme()
        SideEffect {
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
        }
        MyDayTheme(dark) {
            val actions = remember { PlanActions(editor::duplicate, editor::reschedule, day::requestDelete) }
            val habitActions = remember {
                HabitActions(habits::navigate, habits::record, habits::edit, habits::reload, habits::adjust)
            }
            Column(Modifier.fillMaxSize()) {
                AnimatedContent(targetState = destination, modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val sign = if (targetState != Destination.Day) 1 else -1
                        (slideInHorizontally(spring(0.85f, 140f)) { sign * it } + fadeIn()) togetherWith
                            (slideOutHorizontally { -sign * it / 3 } + fadeOut())
                    }, label = "My Day destinations") { shown ->
                    Box(Modifier.fillMaxSize().blockWhen(shown != destination)) {
                        if (shown == Destination.Business) {
                            BusinessRoute(finances, business, documents, dark, day::setDark)
                        } else if (shown == Destination.Habits) {
                            HabitsScreen(tracker, selected, dark, habitActions,
                                day::selectDate, day::followNow, day::setDark)
                        } else {
                            DayScreen(
                                state = state, dark = dark, now = now, retry = day::reload,
                                actions = actions, liveMinute = liveMinute,
                                show = day::show, chooseDate = day::selectDate, today = day::followNow,
                                setDark = day::setDark, setMorning = day::setMorning,
                                openEditor = editor::open, select = day::selectItem, toggle = day::toggleDone,
                                habitShortcut = {
                                    HabitShortcut(tracker, selected, dark) { habits.navigate(true) }
                                },
                                businessShortcut = { BusinessShortcut { business.navigate(true) } },
                                dailyHabits = { date -> DailyHabits(tracker, date, dark, habitActions) },
                            )
                        }
                    }
                }
                if (destination == Destination.Day) DayNoticeBar(
                    state.notice, session != null || state.deleting != null || state.pending.isNotEmpty(),
                    day::resolveNotice,
                )
                if (destination != Destination.Business) tracker.error?.let { message ->
                    Snackbar(Modifier.navigationBarsPadding(), action = {
                        TextButton(onClick = habits::dismissError) { Text("Dismiss") }
                    }) { Text(message) }
                }
            }
            AdjustCheckIn(tracker, habits::enterTotal, habits::closeAdjustment,
                habits::discardAdjustment, habits::record)
            HabitEditor(tracker.editor, habits::change, habits::close, habits::discard) {
                habits.save { if (it != selected) day.selectDate(it) }
            }
            state.deleting?.let { DeletePlanDialog(it, day::resolveDelete) }
            PlannerEditor(
                session = session, items = nearby, dark = dark, change = editor::change,
                close = editor::requestClose, discard = editor::resolveDiscard,
                save = { editor.save(day::savedPlan) },
            )
        }
    }
}
