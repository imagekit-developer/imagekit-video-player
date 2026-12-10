package io.imagekit.videoanalyticsdemo

import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.ui.StyledPlayerView
import io.imagekit.videoanalytics.ErrorInfo
import io.imagekit.videoanalytics.exoplayer2.ImageKitVideoAnalytics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(source: VideoSource, settings: DemoSettings, onBack: () -> Unit, onOpenLog: () -> Unit) {
    val context = LocalContext.current
    val integration = settings.integration
    // Audio focus and becoming noisy pause playback on a call, another app's audio or unplugged headphones.
    val player = remember {
        ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }
    val playerView = remember {
        if (integration == Integration.PLAYER_VIEW) StyledPlayerView(context).also { it.player = player } else null
    }
    // Monitor before the media item is set, as an app usually does: the item's transition opens the view.
    val handle = remember {
        ImageKitVideoAnalytics.monitor(context, player, settings.config(), playerView).also {
            player.setMediaItem(MediaItem.fromUri(source.url))
            player.prepare()
            player.playWhenReady = true
        }
    }
    // Releasing the player ends the view (`viewend`, reason `dispose`) and ships it.
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    Column {
        TopAppBar(
            title = { Text(source.title) },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            actions = { TextButton(onClick = onOpenLog) { Text("Log") } },
        )
        val videoModifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Color.Black)
        when (integration) {
            Integration.PLAYER_VIEW -> AndroidView(factory = { playerView!! }, modifier = videoModifier)
            Integration.TEXTURE_VIEW -> {
                AndroidView(factory = { TextureView(it).also(player::setVideoTextureView) }, modifier = videoModifier)
                Controls(player)
            }
            Integration.SURFACE_VIEW -> {
                AndroidView(factory = { SurfaceView(it).also(player::setVideoSurfaceView) }, modifier = videoModifier)
                Controls(player)
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${integration.label}: ${integration.detail}")
            Text("Ingest: ${settings.ingestUrl ?: "production (SDK default)"}")
            OutlinedButton(onClick = {
                handle.reportError(ErrorInfo("DEMO_REPORTED_ERROR", "Reported from the demo app"))
            }) { Text("Report error") }
        }
        EventLogList(Modifier.weight(1f))
    }
}

@Composable
private fun Controls(player: Player) {
    var playing by remember { mutableStateOf(player.playWhenReady) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { player.seekTo(maxOf(0, player.currentPosition - 10_000)) }) { Text("−10 s") }
        Button(onClick = { player.playWhenReady = !playing }) { Text(if (playing) "Pause" else "Play") }
        OutlinedButton(onClick = { player.seekTo(player.currentPosition + 10_000) }) { Text("+10 s") }
    }
}
