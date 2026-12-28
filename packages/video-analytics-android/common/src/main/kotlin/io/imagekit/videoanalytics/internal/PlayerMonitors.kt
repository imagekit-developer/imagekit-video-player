package io.imagekit.videoanalytics.internal

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.AnalyticsHandle
import io.imagekit.videoanalytics.ErrorInfo
import io.imagekit.videoanalytics.InternalImageKitApi
import io.imagekit.videoanalytics.common.BuildConfig
import io.imagekit.videoanalytics.core.AnalyticsErrorInfo
import io.imagekit.videoanalytics.core.AnalyticsIntegration
import io.imagekit.videoanalytics.core.AnalyticsLogLevel
import io.imagekit.videoanalytics.core.AnalyticsTrackerHandle
import io.imagekit.videoanalytics.core.AnalyticsTrackerOptions
import io.imagekit.videoanalytics.core.AnalyticsTrackerUserConfig
import io.imagekit.videoanalytics.core.MappedAnalyticsError
import io.imagekit.videoanalytics.core.createAnalyticsTracker
import java.lang.ref.WeakReference
import java.util.WeakHashMap

private const val INTEGRATION_NAME = "imagekit-video-analytics-android"

/** Starts tracking for the bindings' `ImageKitVideoAnalytics.monitor`. */
@InternalImageKitApi
object PlayerMonitors {
    /**
     * The monitor of each player. Weak both ways: the player keeps its monitor alive through its listener,
     * and the monitor must not keep the player in this map.
     */
    private val active = WeakHashMap<Any, WeakReference<MonitorHandle>>()

    /** `player` identifies the player for [active]; a second monitor on it disposes the first. */
    @JvmStatic
    fun monitor(
        context: Context,
        player: Any,
        bridge: PlayerBridge,
        config: AnalyticsConfig,
        playerView: View?,
    ): AnalyticsHandle {
        val looper = bridge.applicationLooper
        if (Looper.myLooper() != looper) {
            writeLog(AnalyticsLogLevel.WARN, "analytics disabled: call monitor() on the player's application thread", null)
            return DisabledHandle
        }
        synchronized(active) { active.remove(player)?.get() }?.dispose()

        val handler = Handler(looper)
        val platform = AndroidPlatform(context, handler, config.ingestUrl)
        val density = context.resources.displayMetrics.density.toDouble()
        val viewRef = playerView?.let { WeakReference(it) }
        val signals = PlayerSignals(bridge, platform.looperClock, density) {
            viewRef?.get()?.takeIf { it.width > 0 && it.height > 0 }?.let { Size2D(it.width / density, it.height / density) }
        }
        val clock = platform.looperClock
        // `playerready` is sent at monitor(): player startup is reported as 0 (not measured).
        clock.pinnedMonotonicMs = clock.monotonicNow()
        val tracker = createAnalyticsTracker(
            AnalyticsTrackerOptions(
                config = trackerConfig(config),
                imagekitId = config.imagekitId,
                player = signals,
                platform = platform,
                integration = AnalyticsIntegration(INTEGRATION_NAME, BuildConfig.SDK_VERSION),
            ),
        )
        signals.emitPlayerReady()
        clock.pinnedMonotonicMs = null

        val handle = MonitorHandle(player, signals, tracker)
        signals.onPlaybackStopped = { platform.appLifecycle.flushIfBackgrounded() }
        signals.onReleased = { handle.dispose() }
        signals.start()
        synchronized(active) { active[player] = WeakReference(handle) }
        return handle
    }

    internal fun forget(player: Any, handle: MonitorHandle) {
        synchronized(active) {
            if (active[player]?.get() === handle) active.remove(player)
        }
    }
}

private fun trackerConfig(config: AnalyticsConfig): AnalyticsTrackerUserConfig {
    val mapError = config.mapError?.let { mapper ->
        { info: AnalyticsErrorInfo ->
            mapper.map(ErrorInfo(info.code, info.message, info.context))
                ?.let { MappedAnalyticsError(it.code, it.message, it.context) }
        }
    }
    return AnalyticsTrackerUserConfig(
        userId = config.userId,
        customDimensions = config.customDimensions,
        mapError = mapError,
        debug = config.debug,
    )
}

internal class MonitorHandle(
    player: Any,
    private val signals: PlayerSignals,
    private val tracker: AnalyticsTrackerHandle,
) : AnalyticsHandle {
    private val player = WeakReference(player)
    private var disposed = false

    override fun setCustomDimensions(dimensions: Map<String, String>) {
        tracker.setCustomDimensions(dimensions)
    }

    override fun getCustomDimensions(): Map<String, String> = tracker.getCustomDimensions()

    override fun reportError(error: ErrorInfo) {
        tracker.reportError(AnalyticsErrorInfo(error.code, error.message, error.context))
    }

    override fun setPlayerSize(widthDp: Float, heightDp: Float) {
        signals.setPlayerSize(widthDp.toDouble(), heightDp.toDouble())
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        player.get()?.let { PlayerMonitors.forget(it, this) }
        tracker.dispose()
    }
}

private object DisabledHandle : AnalyticsHandle {
    override fun setCustomDimensions(dimensions: Map<String, String>) {}
    override fun getCustomDimensions(): Map<String, String> = emptyMap()
    override fun reportError(error: ErrorInfo) {}
    override fun setPlayerSize(widthDp: Float, heightDp: Float) {}
    override fun dispose() {}
}
