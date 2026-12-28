// V1 analytics wire format: positional event rows + short context keys.
// Mirror copy lives in video-analytics-ingest-server/internal/wire.
// Field order and key map MUST stay in lockstep with that file, wire-format-v1.ts and WireFormatV1.swift.
//
// Design notes:
//  - `orientation` and `video_source_hostname` are derived server-side from video_source_url + w/h.
//  - `error_context` is truncated to 512 B at encode time.
package io.imagekit.videoanalytics.core

const val WIRE_VERSION = 1

/**
 * Ordered positions for an event row on the wire.
 * Trailing nulls are trimmed by encoder; decoder pads missing positions with null.
 * NEVER reorder or insert; only append (and bump [WIRE_VERSION] for breaking changes).
 */
val EVENT_FIELDS_V1: List<String> = listOf(
    "event_time",                  // 0  — ms epoch (number)
    "event_order",                 // 1
    "event_id",                    // 2
    "event",                       // 3  — IKAnalyticsEventName
    "previous_event",              // 4
    "ms_from_previous_event",      // 5
    "playback_id",                 // 6
    "video_source_url",            // 7
    "video_source_type",           // 8
    "video_width_pixels",          // 9
    "video_height_pixels",         // 10
    "video_total_duration_ms",     // 11
    "playback_time_instant_ms",    // 12
    "playing_time_ms",             // 13
    "video_upscale_percentage",    // 14
    "video_downscale_percentage",  // 15
    "from_position_ms",            // 16
    "to_position_ms",              // 17
    "seek_time_ms",                // 18
    "bitrate",                     // 19
    "played_delta_ms",             // 20
    "rebuffer_duration_ms",        // 21
    "error_code",                  // 22
    "error_message",               // 23
    "view_end_reason",             // 24
    "new_video_source_url",        // 25
    "next_playback_id",            // 26
    "video_startup_time_ms",       // 27
    "player_startup_time_ms",      // 28
    "page_load_time_ms",           // 29
    "audio_codec",                 // 30
    "video_codec",                 // 31
    "error_context",               // 32
    "previous_playback_id",        // 33  — predecessor playback (videochange or warm resume)
    "previous_session_id",         // 34  — predecessor session (warm resume only; gates startup-time MVs server-side)
)

/** Short-key → canonical context field. */
val CONTEXT_KEY_MAP_V1: Map<String, String> = linkedMapOf(
    "ik" to "imagekit_id",
    "s" to "session_id",
    "p" to "player_instance_id",
    "u" to "user_id",
    "url" to "page_url",
    "dw" to "device_display_width",
    "dh" to "device_display_height",
    "dpr" to "device_display_dpr",
    "ua" to "user_agent",
    "ssd" to "session_start_date",
    "sst" to "session_start_time_iso",
    "psw" to "player_software",
    "psv" to "player_software_version",
    "ip" to "imagekit_plugin",
    "ipv" to "imagekit_plugin_version",
    "pw" to "player_width_pixels",
    "ph" to "player_height_pixels",
    "pa" to "player_autoplay",
    "pp" to "player_preload",
    // Custom dimensions object keyed by slot code: `{ cd_1: value, cd_2: value }`.
    // Slots are allocated per tenant in the dashboard; the ingest server stores
    // each entry verbatim in the ClickHouse Map column.
    "cd" to "custom_dimensions",
    "wd" to "webdriver",
)

/** Canonical → short-key (inverse of [CONTEXT_KEY_MAP_V1]). */
val CONTEXT_KEY_MAP_V1_INVERSE: Map<String, String> = CONTEXT_KEY_MAP_V1.entries.associate { (k, v) -> v to k }

/** Wire-format envelope (what's gzipped + base64url-encoded into ?d=). */
class IKAnalyticsIngestRequestV1(
    val v: Int,
    /** batch_id */
    val b: String,
    /** sent_at ms epoch */
    val t: Double,
    /** flush_reason */
    val r: String,
    /** context (short keys) */
    val c: Map<String, Any?>,
    /** positional event rows, trailing nulls trimmed */
    val e: List<List<Any?>>,
) {
    /** The envelope as a JSON object, in the TS key order. */
    val jsonObject: Map<String, Any?> get() = linkedMapOf("v" to v, "b" to b, "t" to t, "r" to r, "c" to c, "e" to e)
}

/**
 * Truncates to at most `maxBytes` of UTF-8, cutting only between characters and appending `…`
 * (3 bytes) when truncated. Sizes are computed from UTF-16 code units, as in TS.
 */
fun truncateBytes(s: String?, maxBytes: Int): String? {
    if (s == null) return null
    val keepBytes = maxBytes - 3
    var bytes = 0
    var cut = 0
    var i = 0
    while (i < s.length) {
        val code = s[i].code
        var size = if (code < 0x80) 1 else if (code < 0x800) 2 else 3
        val isSurrogatePair = code in 0xD800..0xDBFF && i + 1 < s.length && s[i + 1].code in 0xDC00..0xDFFF
        if (isSurrogatePair) size = 4
        bytes += size
        if (bytes > maxBytes) return s.substring(0, cut) + "…"
        if (isSurrogatePair) i++
        if (bytes <= keepBytes) cut = i + 1
        i++
    }
    return s
}

/** UTF-8 byte length, from UTF-16 code units as in TS; a lone surrogate counts as its 3-byte replacement character. */
internal fun utf8Length(s: String): Int {
    var bytes = 0
    var i = 0
    while (i < s.length) {
        val code = s[i].code
        if (code in 0xD800..0xDBFF && i + 1 < s.length && s[i + 1].code in 0xDC00..0xDFFF) {
            bytes += 4
            i++
        } else {
            bytes += if (code < 0x80) 1 else if (code < 0x800) 2 else 3
        }
        i++
    }
    return bytes
}

/** Encode canonical context into short-key wire shape, dropping undefined values. */
fun encodeContextV1(context: IKAnalyticsClientContext): Map<String, Any?> {
    val out = linkedMapOf<String, Any?>()
    for ((longKey, value) in context.entries()) {
        if (value == null) continue
        out[CONTEXT_KEY_MAP_V1_INVERSE[longKey] ?: longKey] = value
    }
    return out
}

/** From the file extension of the URL path; manifests without one (e.g. `manifest(format=…)`) are `other`. */
internal fun deriveVideoSourceType(url: String): VideoSourceType {
    val path = url.takeWhile { it != '?' && it != '#' }.lowercase()
    return when {
        path.endsWith(".m3u8") -> VideoSourceType.HLS
        path.endsWith(".mpd") -> VideoSourceType.DASH
        path.endsWith(".mp4") -> VideoSourceType.MP4
        path.endsWith(".webm") -> VideoSourceType.WEBM
        else -> VideoSourceType.OTHER
    }
}

private val EVENT_TIME = EVENT_FIELDS_V1.indexOf("event_time")
private val VIDEO_SOURCE_TYPE = EVENT_FIELDS_V1.indexOf("video_source_type")
private val ERROR_MESSAGE = EVENT_FIELDS_V1.indexOf("error_message")
private val ERROR_CONTEXT = EVENT_FIELDS_V1.indexOf("error_context")

/** Encodes one event into its positional row, trailing nulls trimmed. A `NaN` is kept and written as null. */
fun encodeEventRowV1(event: AnalyticsEvent, eventTimeMs: Double): List<Any?> {
    val row: MutableList<Any?> = EVENT_FIELDS_V1.mapTo(ArrayList()) { field ->
        val value = event.wireValue(field)
        if (value == "") null else value
    }
    row[EVENT_TIME] = if (eventTimeMs.isFinite()) truncate(eventTimeMs) else null
    event.videoSourceUrl?.takeIf { it.isNotEmpty() }?.let { row[VIDEO_SOURCE_TYPE] = deriveVideoSourceType(it).wire }
    row[ERROR_MESSAGE] = truncateBytes(nonEmpty(event.errorMessage), 256)
    row[ERROR_CONTEXT] = truncateBytes(nonEmpty(event.errorContext), 512)

    var len = row.size
    while (len > 0 && row[len - 1] == null) len--
    return row.subList(0, len).toList()
}

/** `Math.trunc`. */
private fun truncate(x: Double): Double = if (x < 0) kotlin.math.ceil(x) else kotlin.math.floor(x)

/** `s || undefined`. */
private fun nonEmpty(s: String?): String? = if (s.isNullOrEmpty()) null else s

/** Builds the v1 envelope around rows already encoded with [encodeEventRowV1]. */
fun buildIngestRequestV1(
    context: IKAnalyticsClientContext,
    rows: List<List<Any?>>,
    flushReason: FlushReason,
    sentAtMs: Double,
): IKAnalyticsIngestRequestV1 = IKAnalyticsIngestRequestV1(
    v = WIRE_VERSION,
    b = "b_${dateNowMs()}_${randomBase36(8)}",
    t = truncate(sentAtMs),
    r = flushReason.wire,
    c = encodeContextV1(context),
    e = rows,
)
