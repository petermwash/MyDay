package com.nyoike.myday

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nyoike.myday.day.PlannerEditor
import com.nyoike.myday.day.PlannerEditorViewModel
import com.nyoike.myday.day.DayScreen
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.rememberLocalTime
import com.nyoike.myday.ui.theme.MyDayTheme

/**
 * My Day's Android entry point. Owns the window and lifecycle while the Day ViewModel
 * owns navigation and selection. Child screens can be rendered with deterministic preview data.
 */
class MainActivity : ComponentActivity() {
    /**
     * Supplies both Activity-scoped ViewModels with the process repository and distinct
     * saved-state handles. Factory initialization never opens SQLite on the main thread.
     */
    private val factory by lazy {
        val planner = (application as MyDayApplication).planner
        viewModelFactory {
            initializer { DayViewModel(createSavedStateHandle(), planner) }
            initializer { PlannerEditorViewModel(createSavedStateHandle(), planner) }
        }
    }

    /** Reuses one Day controller across rotations and restores its small saved-state keys. */
    private val day by viewModels<DayViewModel> { factory }

    /** Separates unfinished fields and discard confirmation from the committed database rows. */
    private val editor by viewModels<PlannerEditorViewModel> { factory }

    /**
     * Installs the edge-to-edge Compose host and updates both system bars with the chosen theme.
     *
     * @param savedInstanceState State supplied by Android after recreation, null on first launch.
     * The base activity restores the registry before the ViewModel is requested.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by day.uiState.collectAsStateWithLifecycle()
            val session by editor.uiState.collectAsStateWithLifecycle()
            val nearby by editor.nearby.collectAsStateWithLifecycle()
            val now = rememberLocalTime()
            val today by remember(now) { derivedStateOf { now.value.toLocalDate() } }
            LaunchedEffect(today) { day.updateToday(today) }
            val dark = state.dark ?: isSystemInDarkTheme()
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            MyDayTheme(dark) {
                DayScreen(
                    state = state, dark = dark, now = now, retry = day::reload,
                    show = day::show, chooseDate = day::selectDate, today = day::followNow,
                    setDark = day::setDark, setMorning = day::setMorning,
                    openEditor = editor::open, select = day::selectItem, toggle = day::toggleDone,
                )
                PlannerEditor(
                    session = session, items = nearby, dark = dark, change = editor::change,
                    close = editor::requestClose, discard = editor::resolveDiscard,
                    save = { editor.save(day::reveal) },
                )
            }
        }
    }
}
