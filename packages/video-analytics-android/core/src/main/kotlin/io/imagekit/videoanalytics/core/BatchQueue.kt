// Batches analytics events and flushes to ingest server.
// Size-based flush trigger is a heuristic to keep URLs under typical server limits;
// it does not strictly guarantee compliance, especially without gzip.
package io.imagekit.videoanalytics.core

class BatchQueueOptions(
    val ingestUrl: String,
    val flushIntervalMs: Double,
    val maxBatchSize: Int,
    val transport: AnalyticsTransport,
    val debugLog: (String, Any?) -> Unit,
    val clock: AnalyticsClock,
)

class BatchQueue(opts: BatchQueueOptions) {
    private val ingestUrl = opts.ingestUrl
    private val maxBatchSize = opts.maxBatchSize
    private val transport = opts.transport
    private val debugLog = opts.debugLog
    private val clock = opts.clock

    // Without gzip, base64url expands the payload by ~4/3, so the raw-JSON ceiling must be tighter.
    private val rawFlushThreshold =
        if (transport.supportsCompression) ANALYTICS_RAW_JSON_FLUSH_THRESHOLD
        else (ANALYTICS_URL_SAFE_LIMIT_BYTES / 1.37).toInt()
    private val rows = ArrayList<List<Any?>>()

    // UTF-8 byte length of the queued rows' JSON, separators included.
    private var rowsJsonLength = 0
    private var lastContext: IKAnalyticsClientContext? = null
    private var stopInterval: (() -> Unit)? = null
    private var disposed = false

    init {
        stopInterval = scheduleRepeating(clock, { if (rows.isNotEmpty()) doFlush(FlushReason.INTERVAL) }, opts.flushIntervalMs)
    }

    private fun doFlush(reason: FlushReason) {
        val context = lastContext ?: return
        if (rows.isEmpty()) return
        if (disposed && reason != FlushReason.DISPOSE && reason != FlushReason.PAGEHIDE &&
            reason != FlushReason.VISIBILITY_HIDDEN
        ) return
        val req = buildIngestRequestV1(context, ArrayList(rows), reason, clock.now())
        rows.clear()
        rowsJsonLength = 0
        val debugLog = debugLog
        transport.send(req, AnalyticsSendOptions(ingestUrl)) { result ->
            result.fold(
                { sent ->
                    debugLog(
                        "beacon ${req.r}: ${req.e.size} events, ${sent.jsonBytes} B JSON → ${sent.urlBytes} B URL" +
                            if (sent.gzipped) " (gzip)" else " (uncompressed)",
                        null,
                    )
                },
                { err -> debugLog("beacon ${req.r} failed", err) },
            )
        }
    }

    private fun projectedBatchJsonLength(context: IKAnalyticsClientContext): Int {
        val envelope = jsonStringify(buildIngestRequestV1(context, emptyList(), FlushReason.SIZE_LIMIT, clock.now()).jsonObject)
        return utf8Length(envelope) + rowsJsonLength
    }

    /** `row` from [encodeEventRowV1]; `context` is sent once per batch, so it must not change under queued rows. */
    fun push(row: List<Any?>, context: IKAnalyticsClientContext) {
        if (disposed) return
        lastContext = context
        rowsJsonLength += utf8Length(jsonStringify(row)) + if (rows.isNotEmpty()) 1 else 0
        rows.add(row)

        if (rows.size >= maxBatchSize) {
            doFlush(FlushReason.BUFFER_FULL)
            return
        }

        if (projectedBatchJsonLength(context) >= rawFlushThreshold) {
            doFlush(FlushReason.SIZE_LIMIT)
        }
    }

    fun flush(reason: FlushReason) {
        doFlush(reason)
    }

    fun dispose() {
        if (disposed) return
        // Flush BEFORE marking disposed so doFlush actually sends.
        flush(FlushReason.DISPOSE)
        disposed = true
        stopInterval?.invoke()
        stopInterval = null
    }
}
