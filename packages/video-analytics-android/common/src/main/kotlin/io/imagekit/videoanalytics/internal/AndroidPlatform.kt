package io.imagekit.videoanalytics.internal

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.imagekit.videoanalytics.InternalImageKitApi
import io.imagekit.videoanalytics.core.AnalyticsClock
import io.imagekit.videoanalytics.core.AnalyticsLifecycle
import io.imagekit.videoanalytics.core.AnalyticsLogLevel
import io.imagekit.videoanalytics.core.AnalyticsPlatform
import io.imagekit.videoanalytics.core.AnalyticsTransport
import io.imagekit.videoanalytics.core.DeviceContext
import io.imagekit.videoanalytics.core.KeyValueStorage
import io.imagekit.videoanalytics.core.LifecycleHandlers

private const val LOG_TAG = "IKAnalytics"

/** Runs on the tracker's looper: the player's application looper. */
internal class LooperClock(private val handler: Handler) : AnalyticsClock {
    /** While set, `monotonicNow()` returns it, so readings taken together are equal. */
    var pinnedMonotonicMs: Double? = null

    override fun now(): Double = System.currentTimeMillis().toDouble()

    override fun monotonicNow(): Double = pinnedMonotonicMs ?: (SystemClock.elapsedRealtimeNanos() / 1_000_000.0)

    override fun schedule(fn: () -> Unit, delayMs: Double): () -> Unit {
        val runnable = Runnable { fn() }
        val delay = if (delayMs.isNaN() || delayMs < 0) 0L else Math.round(delayMs)
        handler.postDelayed(runnable, delay)
        return { handler.removeCallbacks(runnable) }
    }
}

/** Sessions live in memory; one store shared by every tracker. */
internal object InMemoryStorage : KeyValueStorage {
    private val items = HashMap<String, String>()

    @Synchronized
    override fun getItem(key: String): String? = items[key]

    @Synchronized
    override fun setItem(key: String, value: String) {
        items[key] = value
    }

    @Synchronized
    override fun removeItem(key: String) {
        items.remove(key)
    }
}

/**
 * The app is in the background once none of its activities is started; a rotation (stop + start of a
 * changing activity) is not a move to the background. Android has no reliable "app terminating"
 * signal, so `onUnload` is never sent: the view ends on `player.release()` or `dispose()`.
 */
internal class AppLifecycle(private val application: Application?, private val handler: Handler) : AnalyticsLifecycle {
    private var handlers: LifecycleHandlers? = null
    private val startedActivities = HashSet<Int>()

    var isBackgrounded = false
        private set

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities.add(System.identityHashCode(activity))
            isBackgrounded = false
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities.remove(System.identityHashCode(activity))
            // Its new instance starts right after.
            if (activity.isChangingConfigurations) return
            if (startedActivities.isEmpty() && !isBackgrounded) {
                isBackgrounded = true
                runOnTracker { handlers?.onHidden?.invoke() }
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    override fun subscribe(handlers: LifecycleHandlers): () -> Unit {
        this.handlers = handlers
        application?.registerActivityLifecycleCallbacks(callbacks)
        return {
            application?.unregisterActivityLifecycleCallbacks(callbacks)
            this.handlers = null
        }
    }

    /** While in the background, ships what is queued now instead of at the next interval. */
    fun flushIfBackgrounded() {
        if (isBackgrounded) handlers?.onHidden?.invoke()
    }

    /** Activity callbacks come on the main thread; the tracker may run on another looper. */
    private fun runOnTracker(fn: () -> Unit) {
        if (Looper.myLooper() == handler.looper) fn() else handler.post(fn)
    }
}

/** Receives every line the SDK logs, for the demo app: many phones drop `Log.i` lines, so Logcat may be empty. */
@InternalImageKitApi
object AnalyticsLogListener {
    @Volatile
    @JvmStatic
    var onLog: ((isWarning: Boolean, message: String) -> Unit)? = null
}

internal fun writeLog(level: AnalyticsLogLevel, message: String, data: Any?) {
    val throwable = data as? Throwable
    val line = if (data == null || throwable != null) message else "$message $data"
    when (level) {
        AnalyticsLogLevel.DEBUG -> Log.i(LOG_TAG, "[IK Analytics] $line", throwable)
        AnalyticsLogLevel.WARN -> Log.w(LOG_TAG, "[IK Analytics] $line", throwable)
    }
    try {
        AnalyticsLogListener.onLog?.invoke(level == AnalyticsLogLevel.WARN, if (throwable != null) "$line: $throwable" else line)
    } catch (_: Exception) {
    }
}

internal class AndroidPlatform(context: Context, handler: Handler, ingestUrl: String?) : AnalyticsPlatform {
    private val appContext: Context = context.applicationContext ?: context
    val looperClock = LooperClock(handler)
    val appLifecycle = AppLifecycle(appContext as? Application, handler)

    override val clock: AnalyticsClock get() = looperClock
    override val storage: KeyValueStorage get() = InMemoryStorage
    override val lifecycle: AnalyticsLifecycle get() = appLifecycle
    override val transport: AnalyticsTransport =
        beaconTransport(handler).let { if (ingestUrl != null) IngestUrlOverrideTransport(it, ingestUrl) else it }

    override fun log(level: AnalyticsLogLevel, message: String, data: Any?) {
        writeLog(level, message, data)
    }

    /** Screen in dp (as CSS px on web, points on iOS), portrait like iOS's fixed coordinate space. */
    override fun getDeviceContext(): DeviceContext {
        val metrics = appContext.resources.displayMetrics
        val density = metrics.density.toDouble()
        val short = minOf(metrics.widthPixels, metrics.heightPixels)
        val long = maxOf(metrics.widthPixels, metrics.heightPixels)
        return DeviceContext(
            pageUrl = "",
            deviceDisplayWidth = Math.round(short / density).toDouble(),
            deviceDisplayHeight = Math.round(long / density).toDouble(),
            deviceDisplayDpr = density,
            userAgent = System.getProperty("http.agent") ?: "",
        )
    }
}
