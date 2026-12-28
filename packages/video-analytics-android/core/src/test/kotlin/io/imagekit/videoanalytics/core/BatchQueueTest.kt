package io.imagekit.videoanalytics.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BatchQueueTest {
    private class ManualClock : AnalyticsClock {
        override fun now() = 1_767_225_600_123.7
        override fun monotonicNow() = 0.0
        override fun schedule(fn: () -> Unit, delayMs: Double): () -> Unit = {}
    }

    private class Recorder : AnalyticsTransport {
        override val supportsCompression = true
        val sent = ArrayList<IKAnalyticsIngestRequestV1>()
        override fun send(request: IKAnalyticsIngestRequestV1, options: AnalyticsSendOptions, completion: (Result<SentBeacon>) -> Unit) {
            sent.add(request)
        }
    }

    private val context = IKAnalyticsClientContext(
        imagekitId = "ik1", sessionId = "s1", playerInstanceId = "p1", userId = null, pageUrl = "",
        deviceDisplayWidth = 390.0, deviceDisplayHeight = 844.0, deviceDisplayDpr = 3.0, userAgent = "ua",
        sessionStartDate = "2026-01-01", sessionStartTimeIso = null, playerSoftware = null, playerSoftwareVersion = null,
        imagekitPlugin = null, imagekitPluginVersion = null, customDimensions = null, webdriver = null,
    )

    private fun queue(transport: Recorder) = BatchQueue(
        BatchQueueOptions(
            ingestUrl = ANALYTICS_INGEST_URL,
            flushIntervalMs = ANALYTICS_FLUSH_INTERVAL_MS,
            maxBatchSize = ANALYTICS_MAX_BATCH_SIZE,
            transport = transport,
            debugLog = { _, _ -> },
            clock = ManualClock(),
        ),
    )

    /** 1000 `é`: 1000 UTF-16 code units but 2000 UTF-8 bytes. */
    private fun wideRow() = listOf<Any?>(0.0, 1.0, "e", "timeupdate", null, 0.0, "p1", "é".repeat(1000))

    @Test
    fun batchSizeCountsUtf8Bytes() {
        val transport = Recorder()
        val q = queue(transport)
        q.push(wideRow(), context)
        q.push(wideRow(), context)
        assertEquals(0, transport.sent.size)
        q.push(wideRow(), context)
        assertEquals(listOf("size_limit"), transport.sent.map { it.r })
        assertEquals(3, transport.sent[0].e.size)
    }

    @Test
    fun envelopeSentAtIsWholeMs() {
        val transport = Recorder()
        val q = queue(transport)
        q.push(wideRow(), context)
        q.flush(FlushReason.MANUAL)
        assertEquals("1767225600123", jsonNumberString(transport.sent.single().t))
    }

    @Test
    fun utf8Length() {
        assertEquals(0, utf8Length(""))
        assertEquals(1 + 2 + 3 + 4, utf8Length("aé中😀"))
        assertEquals(3, utf8Length("\ud800"))
        assertEquals("Ünïcödé 😀 / \"q\"".toByteArray(Charsets.UTF_8).size, utf8Length("Ünïcödé 😀 / \"q\""))
    }
}
