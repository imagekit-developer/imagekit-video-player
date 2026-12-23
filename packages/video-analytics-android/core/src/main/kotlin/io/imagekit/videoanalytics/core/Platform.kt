package io.imagekit.videoanalytics.core

/** Synchronous key-value store used to persist the analytics session across launches. */
interface KeyValueStorage {
    fun getItem(key: String): String?
    fun setItem(key: String, value: String)
    fun removeItem(key: String)
}

interface AnalyticsClock {
    /** Wall-clock time, whole ms since epoch (as `Date.now()`). */
    fun now(): Double

    /** Monotonic time in ms; only differences between readings are meaningful. */
    fun monotonicNow(): Double

    /**
     * Runs `fn` once after `delayMs`, on the tracker's thread. Returns a cancel function; calling it after
     * `fn` ran, or twice, does nothing.
     */
    fun schedule(fn: () -> Unit, delayMs: Double): () -> Unit
}

class LifecycleHandlers(
    /**
     * Host moved to the background (app backgrounded). Ships the played time counted so far and
     * what is pending, without ending the view or stopping counting.
     */
    val onHidden: () -> Unit,
    /** Host is being torn down; last chance to emit a closing event and ship it. */
    val onUnload: () -> Unit,
    /**
     * Host is frozen but may resume where it left off, or be discarded without another signal.
     * Ships what is pending without ending the view.
     */
    val onSuspend: () -> Unit,
)

interface AnalyticsLifecycle {
    fun subscribe(handlers: LifecycleHandlers): () -> Unit
}

data class SentBeacon(
    val jsonBytes: Int,
    val urlBytes: Int,
    val gzipped: Boolean,
)

data class AnalyticsSendOptions(val ingestUrl: String)

interface AnalyticsTransport {
    /** Whether payloads are gzipped; uncompressed payloads get a tighter batch-size ceiling. */
    val supportsCompression: Boolean

    /** Completes with a failure when the request could not be sent. */
    fun send(request: IKAnalyticsIngestRequestV1, options: AnalyticsSendOptions, completion: (Result<SentBeacon>) -> Unit)
}

enum class AnalyticsLogLevel { DEBUG, WARN }

data class DeviceContext(
    val pageUrl: String,
    val deviceDisplayWidth: Double,
    val deviceDisplayHeight: Double,
    val deviceDisplayDpr: Double,
    val userAgent: String,
    val webdriver: Boolean? = null,
)

interface AnalyticsPlatform {
    val clock: AnalyticsClock

    /** Holds the session. Pass the same object to every tracker so they share one session store. */
    val storage: KeyValueStorage
    val lifecycle: AnalyticsLifecycle
    val transport: AnalyticsTransport
    fun log(level: AnalyticsLogLevel, message: String, data: Any?)
    fun getDeviceContext(): DeviceContext

    /**
     * Time from host start (app launch) to tracker init, in ms.
     * When `null` (the default), page load is not measured: it is sent as 0, which the dashboard excludes.
     */
    fun getPageLoadTimeMs(initMonotonicMs: Double): Double? = null
}
