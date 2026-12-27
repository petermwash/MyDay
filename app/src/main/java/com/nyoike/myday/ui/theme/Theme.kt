package com.nyoike.myday.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Material roles for controls on the dark canvas. Cyan foregrounds remain clear on charcoal. */
private val DarkScheme = darkColorScheme(
    primary = DarkClock.dial.first(), onPrimary = Ink,
    surface = Color(0xFF1A1A1C), onSurface = Color.White,
    background = Ink, onBackground = Color.White,
    onSurfaceVariant = Color(0xFFBEBEC7), outlineVariant = Color(0xFF39393F),
)

/** The light canvas uses a warm paper base and white controls from the original dashboard. */
private val LightScheme = lightColorScheme(
    primary = LightClock.dial.first(), onPrimary = Color.White,
    surface = Color.White, onSurface = Color(0xFF1D1D1D),
    background = Paper, onBackground = Color(0xFF1D1D1D),
    onSurfaceVariant = Color(0xFF59565F), outlineVariant = Color(0xFFDEDAD5),
)

/**
 * Supplies fixed My Day colors so the user's wallpaper cannot replace the clock gradients.
 *
 * @param darkTheme Current appearance. Previews may override the system choice.
 * @param content UI rendered with the same surface, text roles and type scale as the clock.
 */
@Composable
fun MyDayTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = Typography,
        content = content,
    )
}
