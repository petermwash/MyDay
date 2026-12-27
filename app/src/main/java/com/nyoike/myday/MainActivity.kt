package com.nyoike.myday

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nyoike.myday.day.DayScreen
import com.nyoike.myday.day.DayViewModel
import com.nyoike.myday.day.rememberLocalTime
import com.nyoike.myday.ui.theme.MyDayTheme

/**
 * My Day's Android entry point. Owns the window and lifecycle while the Day ViewModel
 * owns navigation and selection. Child screens can be rendered with deterministic preview data.
 */
class MainActivity : ComponentActivity() {
    /** Reuses one Day controller across rotations and restores its small saved-state keys. */
    private val day by viewModels<DayViewModel>()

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
            val dark = state.dark ?: isSystemInDarkTheme()
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            MyDayTheme(dark) {
                DayScreen(
                    state = state, dark = dark, now = rememberLocalTime(),
                    show = day::show, chooseDate = day::selectDate, today = day::followNow,
                    setDark = day::setDark, setMorning = day::setMorning,
                )
            }
        }
    }
}
