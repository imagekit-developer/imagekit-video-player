package io.imagekit.videoanalytics

/** An error as reported to analytics. */
data class ErrorInfo @JvmOverloads constructor(
    /** For player errors, `PlaybackException.getErrorCodeName()`, e.g. `ERROR_CODE_IO_BAD_HTTP_STATUS`. */
    val code: String,
    val message: String? = null,
    /** JSON with `http_status`, the failing `url` and `playhead_ms` when known. */
    val context: String? = null,
)

/** Replacement values from [ErrorMapper]; `null` fields keep the original value. */
data class MappedError @JvmOverloads constructor(
    val code: String? = null,
    val message: String? = null,
    val context: String? = null,
)

/** Rewrites an error before it is reported; return `null` to keep it. */
fun interface ErrorMapper {
    fun map(error: ErrorInfo): MappedError?
}

/**
 * What to report and how. From Kotlin, `AnalyticsConfig("your_imagekit_id", userId = "u1")`; from Java,
 * `new AnalyticsConfig.Builder("your_imagekit_id").userId("u1").build()`.
 */
class AnalyticsConfig @JvmOverloads constructor(
    val imagekitId: String,
    val userId: String? = null,
    /**
     * Keys `cd_1`, `cd_2`, …; each slot must be registered in the ImageKit dashboard. Values over
     * 256 bytes are dropped by the server.
     */
    val customDimensions: Map<String, String>? = null,
    val mapError: ErrorMapper? = null,
    /** Logs every event and beacon to Logcat, tag `IKAnalytics`. */
    val debug: Boolean = false,
) {
    /** Ingest endpoint; `null` sends to production. */
    @InternalImageKitApi
    var ingestUrl: String? = null

    class Builder(private val imagekitId: String) {
        private var userId: String? = null
        private var customDimensions: Map<String, String>? = null
        private var mapError: ErrorMapper? = null
        private var debug = false
        private var ingestUrl: String? = null

        fun userId(userId: String?) = apply { this.userId = userId }
        fun customDimensions(customDimensions: Map<String, String>?) = apply { this.customDimensions = customDimensions }
        fun mapError(mapError: ErrorMapper?) = apply { this.mapError = mapError }
        fun debug(debug: Boolean) = apply { this.debug = debug }

        @InternalImageKitApi
        fun ingestUrl(ingestUrl: String?) = apply { this.ingestUrl = ingestUrl }

        fun build(): AnalyticsConfig =
            AnalyticsConfig(imagekitId, userId, customDimensions, mapError, debug).also { it.ingestUrl = ingestUrl }
    }
}
