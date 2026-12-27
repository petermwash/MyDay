package com.nyoike.myday

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.nyoike.myday.ui.theme.MyDayTheme

/**
 * Hosts the Compose content for My Day and owns Android window configuration.
 *
 * Android starts this activity through the launcher intent. Keeping the host free of
 * scheduling logic lets the same content render in previews and device tests.
 */
class MainActivity : ComponentActivity() {
    /**
     * Enables edge-to-edge drawing and installs the themed root exactly once per creation.
     *
     * @param savedInstanceState Previous instance state, or null on a fresh launch.
     * Restoration is delegated to the activity and Compose state registries.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyDayTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Greeting(
                        name = "Android",
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

/**
 * Renders the original starter label during build recovery.
 *
 * @param name Display name inserted into the greeting.
 * @param modifier Layout supplied by the host, including the scaffold's safe padding.
 */
@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(
        text = "Hello $name!",
        modifier = modifier
    )
}

/** Renders the same starter content without requiring an Android activity. */
@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    MyDayTheme {
        Greeting("Android")
    }
}
