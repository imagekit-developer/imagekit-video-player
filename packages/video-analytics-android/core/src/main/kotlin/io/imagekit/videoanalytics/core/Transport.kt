// Transport for v1 analytics ingest: gzip → base64url → GET ?d=…&z=<g|r>.
package io.imagekit.videoanalytics.core

private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/** Base64url-encode bytes (RFC 4648 §5, no padding). `java.util.Base64` needs Android API 26. */
internal fun base64urlEncode(bytes: ByteArray): String {
    val out = StringBuilder((bytes.size + 2) / 3 * 4)
    var i = 0
    while (i + 2 < bytes.size) {
        val n = (bytes[i].toInt() and 0xFF shl 16) or (bytes[i + 1].toInt() and 0xFF shl 8) or (bytes[i + 2].toInt() and 0xFF)
        out.append(BASE64URL[n shr 18 and 63]).append(BASE64URL[n shr 12 and 63])
            .append(BASE64URL[n shr 6 and 63]).append(BASE64URL[n and 63])
        i += 3
    }
    val rest = bytes.size - i
    if (rest == 1) {
        val n = bytes[i].toInt() and 0xFF shl 16
        out.append(BASE64URL[n shr 18 and 63]).append(BASE64URL[n shr 12 and 63])
    } else if (rest == 2) {
        val n = (bytes[i].toInt() and 0xFF shl 16) or (bytes[i + 1].toInt() and 0xFF shl 8)
        out.append(BASE64URL[n shr 18 and 63]).append(BASE64URL[n shr 12 and 63]).append(BASE64URL[n shr 6 and 63])
    }
    return out.toString()
}

class BeaconTransportOptions(
    /** Gzips UTF-8 text. Omit when the host has no gzip; payloads are then sent uncompressed. */
    val gzip: ((ByteArray) -> ByteArray)? = null,
    /**
     * Fire-and-forget GET; the response is never read. `keepalive` is set only for unload-time
     * flushes, where the request must outlive the app teardown. Throws when the request fails.
     */
    val sendGet: (url: String, keepalive: Boolean) -> Unit,
    /** Runs gzip and the request off the tracker's thread. Defaults to running them inline. */
    val runInBackground: (() -> Unit) -> Unit = { it() },
    /** Brings the completion back to the tracker's thread. Defaults to calling it inline. */
    val runOnTrackerThread: (() -> Unit) -> Unit = { it() },
)

fun createBeaconTransport(options: BeaconTransportOptions): AnalyticsTransport = BeaconTransport(options)

private class BeaconTransport(private val options: BeaconTransportOptions) : AnalyticsTransport {
    override val supportsCompression: Boolean get() = options.gzip != null

    private fun compress(json: ByteArray): ByteArray? {
        val gzip = options.gzip ?: return null
        return try {
            gzip(json)
        } catch (e: Exception) {
            null
        }
    }

    override fun send(request: IKAnalyticsIngestRequestV1, options: AnalyticsSendOptions, completion: (Result<SentBeacon>) -> Unit) {
        val ingestUrl = options.ingestUrl
        val json = try {
            jsonStringify(request.jsonObject)
        } catch (e: Exception) {
            completion(Result.failure(e))
            return
        }
        val isUnloadFlush = request.r == FlushReason.PAGEHIDE.wire ||
            request.r == FlushReason.VISIBILITY_HIDDEN.wire ||
            request.r == FlushReason.DISPOSE.wire
        this.options.runInBackground {
            val result = try {
                val jsonUtf8 = json.toByteArray(Charsets.UTF_8)
                val gzipped = compress(jsonUtf8)
                val payload = gzipped ?: jsonUtf8
                val encodingTag = if (gzipped != null) "g" else "r"

                val sep = if (ingestUrl.contains("?")) "&" else "?"
                val url = "$ingestUrl${sep}d=${base64urlEncode(payload)}&z=$encodingTag"
                this.options.sendGet(url, isUnloadFlush)
                Result.success(SentBeacon(jsonUtf8.size, url.length, gzipped != null))
            } catch (e: Exception) {
                Result.failure(e)
            }
            this.options.runOnTrackerThread { completion(result) }
        }
    }
}
