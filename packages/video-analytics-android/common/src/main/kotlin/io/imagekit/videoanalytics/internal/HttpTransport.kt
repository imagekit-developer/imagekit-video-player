package io.imagekit.videoanalytics.internal

import android.os.Handler
import io.imagekit.videoanalytics.core.AnalyticsSendOptions
import io.imagekit.videoanalytics.core.AnalyticsTransport
import io.imagekit.videoanalytics.core.BeaconTransportOptions
import io.imagekit.videoanalytics.core.IKAnalyticsIngestRequestV1
import io.imagekit.videoanalytics.core.SentBeacon
import io.imagekit.videoanalytics.core.createBeaconTransport
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream

private const val TIMEOUT_MS = 15_000

/** Gzip and sending both run on this one thread, shared by every tracker. */
private val beaconExecutor: ExecutorService by lazy {
    Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "IKAnalytics-beacon").apply { isDaemon = true }
    }
}

internal fun gzip(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { it.write(bytes) }
    return out.toByteArray()
}

/** Completes when the request has finished; the response body is never read. */
private fun sendGet(url: String, @Suppress("UNUSED_PARAMETER") keepalive: Boolean) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        val status = connection.responseCode
        (if (status < 400) connection.inputStream else connection.errorStream)?.close()
    } finally {
        connection.disconnect()
    }
}

/** Completions come back on `handler`, the tracker's looper. */
internal fun beaconTransport(handler: Handler): AnalyticsTransport = createBeaconTransport(
    BeaconTransportOptions(
        gzip = ::gzip,
        sendGet = ::sendGet,
        runInBackground = { beaconExecutor.execute(it) },
        runOnTrackerThread = { handler.post(it) },
    ),
)

/** Sends to `ingestUrl` instead of the core's endpoint (`AnalyticsConfig.ingestUrl`). */
internal class IngestUrlOverrideTransport(
    private val inner: AnalyticsTransport,
    private val ingestUrl: String,
) : AnalyticsTransport {
    override val supportsCompression: Boolean get() = inner.supportsCompression

    override fun send(request: IKAnalyticsIngestRequestV1, options: AnalyticsSendOptions, completion: (Result<SentBeacon>) -> Unit) {
        inner.send(request, AnalyticsSendOptions(ingestUrl), completion)
    }
}
