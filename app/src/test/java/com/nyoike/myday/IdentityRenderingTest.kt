package com.nyoike.myday

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import com.nyoike.myday.access.Access
import com.nyoike.myday.access.UnlockScreen
import com.nyoike.myday.ui.theme.MyDayTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Render the native app vector using Android's own drawable machinery. All files come
 * from an isolated, public lock surface. No production window capture is necessary.
 */
@RunWith(RobolectricTestRunner::class)
class IdentityRenderingTest {
    /** The plain fixture Activity renders only the supplied public content. */
    @get:Rule
    val screen = createAndroidComposeRule<ComponentActivity>()

    /** Save deterministic review artwork and density-specific fallbacks under Gradle's output tree. */
    private fun Bitmap.write(name: String, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG) {
        val file = File("build/reports/identity", name)
        file.parentFile?.mkdirs()
        file.outputStream().use { assertTrue(compress(format, 100, it)) }
    }

    /**
     * Map the central 72 units of the adaptive layer onto the requested icon bounds.
     * A solid square is used for store artwork. Legacy masks are painted behind the
     * same mark with antialiased edges, leaving transparent corners for the launcher.
     */
    private fun mark(size: Int, round: Boolean? = null): Bitmap {
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = screen.activity.getColor(R.color.brand_blue) }
        val radius = size * if (round == true) 0.5f else 0.24f
        if (round == null) canvas.drawColor(paint.color)
        else canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, paint)
        val padding = size / 4
        requireNotNull(screen.activity.getDrawable(R.drawable.ic_launcher_foreground)).apply {
            setBounds(-padding, -padding, size + padding, size + padding)
            draw(canvas)
        }
        return image
    }

    /** Verify the manifest points to the adaptive layers and render each native fallback without color loss. */
    @Test
    fun launcherResources() {
        val activity = screen.activity
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val adaptive = activity.getDrawable(id) as AdaptiveIconDrawable
            assertNotNull(adaptive.monochrome)
            assertNotNull(adaptive.background)
        }
        val master = mark(512)
        assertEquals(activity.getColor(R.color.brand_blue), master.getPixel(0, 0))
        assertEquals(activity.getColor(R.color.brand_sun), master.getPixel(389, 123))
        assertEquals(activity.getColor(R.color.brand_paper), master.getPixel(80, 256))
        master.write("my-day-512.png")
        for ((density, size) in mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)) {
            for (round in listOf(false, true)) {
                val icon = mark(size, round)
                assertEquals(0, Color.alpha(icon.getPixel(0, 0)))
                val name = if (round) "ic_launcher_round" else "ic_launcher"
                icon.write("mipmap-$density/$name.webp", Bitmap.CompressFormat.WEBP_LOSSLESS)
            }
        }
    }

    /** The lock screen must remain readable on both of My Day's original surfaces after cancellation. */
    @Test
    fun lightAndDarkLockScreens() {
        val dark = mutableStateOf(false)
        screen.setContent { MyDayTheme(dark.value) { UnlockScreen(Access.Retry, {}, {}) } }
        for (night in listOf(false, true)) {
            screen.runOnIdle { dark.value = night }
            screen.onNodeWithTag("unlock").assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(48f)).assertIsEnabled()
            screen.onNodeWithText("Use screen lock").assertIsDisplayed()
            screen.runOnIdle { screen.activity.window.decorView.drawToBitmap() }
                .write(if (night) "locked-dark.png" else "locked-light.png")
        }
    }

    /** A phone with large text and no configured credential must still reach Android's security settings. */
    @Config(qualifiers = "w320dp-h640dp-normal-mdpi", fontScale = 2f)
    @Test
    fun settingsAtDoubleTextSize() {
        screen.setContent { MyDayTheme(false) { UnlockScreen(Access.Setup, {}, {}) } }
        screen.onNodeWithText("Open security settings").performScrollTo().assertIsDisplayed().assertHasClickAction()
        screen.runOnIdle { screen.activity.window.decorView.drawToBitmap() }.write("setup-large.png")
    }
}
