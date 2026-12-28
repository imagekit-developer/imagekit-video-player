package io.imagekit.videoanalyticsdemo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

private sealed class Screen {
    object Sources : Screen()
    class Player(val source: VideoSource) : Screen()
    object Settings : Screen()
    class Log(val back: Screen) : Screen()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        EventLog.start()
        val settings = DemoSettings(this)
        settings.applyLaunchExtras(intent.extras)
        // `--es autoplay hls|dash|mp4|broken` opens that source, for scripted runs.
        val autoplay = VideoSource.presets.firstOrNull { it.key == intent.getStringExtra("autoplay") }

        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        var screen by remember { mutableStateOf<Screen>(autoplay?.let { Screen.Player(it) } ?: Screen.Sources) }
                        BackHandler(enabled = screen != Screen.Sources) {
                            screen = (screen as? Screen.Log)?.back ?: Screen.Sources
                        }
                        when (val current = screen) {
                            Screen.Sources -> SourceListScreen(
                                settings,
                                onPlay = { screen = Screen.Player(it) },
                                onSettings = { screen = Screen.Settings },
                                onOpenLog = { screen = Screen.Log(Screen.Sources) },
                            )
                            is Screen.Player -> PlayerScreen(
                                current.source,
                                settings,
                                onBack = { screen = Screen.Sources },
                                onOpenLog = { screen = Screen.Log(current) },
                            )
                            Screen.Settings -> SettingsScreen(settings, onBack = { screen = Screen.Sources })
                            is Screen.Log -> EventLogScreen(onBack = { screen = current.back })
                        }
                    }
                }
            }
        }
    }
}
