package io.imagekit.videoanalyticsdemo

import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.InternalImageKitApi

enum class IngestEnvironment(val key: String, val label: String) {
    STAGE("stage", "Stage"),
    PRODUCTION("production", "Production"),
    CUSTOM("custom", "Custom"),
}

/** How the video is drawn; each gives the SDK the player size a different way. */
enum class Integration(val key: String, val label: String, val detail: String) {
    PLAYER_VIEW("playerView", "PlayerView", "StyledPlayerView, passed to monitor()"),
    TEXTURE_VIEW("textureView", "TextureView", "Custom surface, size from the player"),
    SURFACE_VIEW("surfaceView", "SurfaceView", "Custom surface, size from the player"),
}

const val STAGE_INGEST_URL = "https://stage-ikedge.imagekit.io/b"
private const val SLOTS = 10

/** Saved settings; launch extras override them for one run without saving. Changes apply to the next video. */
class DemoSettings(context: Context) {
    private val prefs = context.getSharedPreferences("demo", Context.MODE_PRIVATE)

    var imagekitId by mutableStateOf(prefs.getString("imagekitId", null) ?: "nnstage")
    var ingestEnvironment by mutableStateOf(
        IngestEnvironment.entries.firstOrNull { it.key == prefs.getString("ingestEnvironment", null) } ?: IngestEnvironment.STAGE,
    )
    var customIngestUrl by mutableStateOf(prefs.getString("customIngestUrl", null) ?: "http://10.0.2.2:8787/b")
    var userId by mutableStateOf(prefs.getString("userId", null) ?: "")
    var customDimensions by mutableStateOf((1..SLOTS).map { prefs.getString("cd_$it", null) ?: "" })
    var debug by mutableStateOf(prefs.getBoolean("debug", true))
    var integration by mutableStateOf(
        Integration.entries.firstOrNull { it.key == prefs.getString("integration", null) } ?: Integration.PLAYER_VIEW,
    )

    /**
     * `adb shell am start -n io.imagekit.videoanalyticsdemo/.MainActivity --es autoplay hls --es integration textureView
     * --es ingestEnvironment custom --es customIngestUrl http://10.0.2.2:8787/b`
     */
    fun applyLaunchExtras(extras: Bundle?) {
        extras ?: return
        extras.getString("integration")?.let { key -> Integration.entries.firstOrNull { it.key == key }?.let { integration = it } }
        extras.getString("ingestEnvironment")?.let { key ->
            IngestEnvironment.entries.firstOrNull { it.key == key }?.let { ingestEnvironment = it }
        }
        extras.getString("customIngestUrl")?.let { customIngestUrl = it }
        extras.getString("imagekitId")?.let { imagekitId = it }
    }

    fun save() {
        prefs.edit().apply {
            putString("imagekitId", imagekitId)
            putString("ingestEnvironment", ingestEnvironment.key)
            putString("customIngestUrl", customIngestUrl)
            putString("userId", userId)
            customDimensions.forEachIndexed { i, value -> putString("cd_${i + 1}", value) }
            putBoolean("debug", debug)
            putString("integration", integration.key)
        }.apply()
    }

    /** `null` sends to production, the SDK's default. */
    val ingestUrl: String?
        get() = when (ingestEnvironment) {
            IngestEnvironment.STAGE -> STAGE_INGEST_URL
            IngestEnvironment.PRODUCTION -> null
            IngestEnvironment.CUSTOM -> customIngestUrl.trim().ifEmpty { null }
        }

    /** `ingestUrl` is internal API: apps normally can't set it and always send to production. */
    @OptIn(InternalImageKitApi::class)
    fun config(): AnalyticsConfig = AnalyticsConfig.Builder(imagekitId.trim())
        .userId(userId.trim().ifEmpty { null })
        .customDimensions(
            customDimensions.withIndex()
                .filter { it.value.isNotBlank() }
                .associate { "cd_${it.index + 1}" to it.value.trim() }
                .ifEmpty { null },
        )
        .debug(debug)
        .ingestUrl(ingestUrl)
        .build()
}
