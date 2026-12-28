package com.nyoike.myday.access

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nyoike.myday.R

/**
 * The same padded layer used by the adaptive launcher and system splash. The circle
 * covers the visible 72 dp of a 108 dp adaptive canvas. The adjacent title names the
 * app to TalkBack, so the graphic is decorative and does not receive a second stop.
 */
@Composable
internal fun MyDayBadge(modifier: Modifier = Modifier) {
    val blue = colorResource(R.color.brand_blue)
    Image(painterResource(R.drawable.ic_launcher_foreground), null,
        modifier.aspectRatio(1f).drawBehind { drawCircle(blue, size.minDimension / 3f) })
}

/**
 * Public screen used before any planning or ledger UI exists. The spring changes the
 * height of status and action rows only. The protected composition is never faded
 * through this surface. At high font scales every action remains vertically reachable.
 *
 * @param state Current lock outcome with no reference to private app data.
 * @param verify Explicit retry or credential-only request, both handled by Android.
 * @param settings Open the system security settings to configure a missing screen lock.
 */
@Composable
internal fun UnlockScreen(state: Access, verify: (Challenge) -> Unit, settings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val busy = state == Access.Prompt || state == Access.Credential
    val setup = state == Access.Setup
    val message = when (state) {
        Access.Setup -> R.string.screen_lock_required
        Access.Retry -> R.string.auth_cancelled
        Access.Unavailable -> R.string.auth_unavailable
        else -> R.string.screen_locked
    }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()
        .verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp)
        .testTag("privacy-screen"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        MyDayBadge(Modifier.width(168.dp))
        Text(stringResource(R.string.app_name), Modifier.semantics { heading() },
            color = colors.onBackground, style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Black)
        Column(Modifier.widthIn(max = 360.dp).animateContentSize(spring(0.85f, 180f)),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(message), Modifier.padding(top = 10.dp, bottom = 28.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
            Button(modifier = Modifier.heightIn(min = 54.dp).testTag("unlock"),
                enabled = !busy, shape = CircleShape,
                onClick = { if (setup) settings() else verify(Challenge.Biometric) }) {
                Icon(painterResource(R.drawable.ic_unlock), null, Modifier.size(21.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(if (setup) R.string.setup_screen_lock else R.string.unlock_action),
                    textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
            }
            if (state == Access.Retry || state == Access.Unavailable) {
                TextButton(onClick = { verify(Challenge.Credential) }) {
                    Text(stringResource(R.string.use_screen_lock))
                }
            }
        }
    }
}
