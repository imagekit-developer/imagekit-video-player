package io.imagekit.videoanalytics.core

import kotlin.math.abs
import kotlin.math.floor

enum class IKAnalyticsEventName(val wire: String) {
    SESSIONINIT("sessioninit"),
    PLAYERREADY("playerready"),
    VIEWINIT("viewinit"),
    VIEWSTARTED("viewstarted"),
    VIDEOCHANGE("videochange"),
    PLAY("play"),
    PLAYING("playing"),
    PAUSE("pause"),
    TIMEUPDATE("timeupdate"),
    SEEKING("seeking"),
    SEEKED("seeked"),
    REBUFFERSTART("rebufferstart"),
    REBUFFEREND("rebufferend"),
    RENDITIONCHANGE("renditionchange"),
    ERROR("error"),
    ENDED("ended"),
    VIEWEND("viewend"),
}

enum class VideoSourceType(val wire: String) {
    HLS("hls"),
    DASH("dash"),
    MP4("mp4"),
    WEBM("webm"),
    OTHER("other"),
}

enum class ViewEndReason(val wire: String) {
    VIDEOCHANGE("videochange"),
    ERROR("error"),
    DISPOSE("dispose"),
    NAVIGATION("navigation"),
    SESSIONROTATE("sessionrotate"),
}

/** The batch context, shared by reference like the TS object: a flush encodes it as it is then. */
class IKAnalyticsClientContext(
    var imagekitId: String,
    var sessionId: String,
    var playerInstanceId: String,
    var userId: String?,
    var pageUrl: String,
    var deviceDisplayWidth: Double,
    var deviceDisplayHeight: Double,
    var deviceDisplayDpr: Double,
    var userAgent: String,
    /** YYYY-MM-DD */
    var sessionStartDate: String,
    var sessionStartTimeIso: String?,
    var playerSoftware: String?,
    var playerSoftwareVersion: String?,
    var imagekitPlugin: String?,
    var imagekitPluginVersion: String?,
    /**
     * Per-session custom dimensions, keyed by slot code (`cd_1`, `cd_2`, …).
     * Slot codes are allocated in the dashboard (Settings → Video Analytics →
     * Custom Dimensions). Stored verbatim on the server in the matching slot.
     */
    var customDimensions: Map<String, String>?,
    /** Only sent when true (host driven by automation). */
    var webdriver: Boolean?,
) {
    var playerHeightPixels: Double? = null
    var playerWidthPixels: Double? = null
    var playerAutoplay: Boolean? = null
    var playerPreload: String? = null

    /** Every field under its canonical (long) wire name; `null` is undefined. */
    internal fun entries(): List<Pair<String, Any?>> = listOf(
        "imagekit_id" to imagekitId,
        "session_id" to sessionId,
        "player_instance_id" to playerInstanceId,
        "user_id" to userId,
        "page_url" to pageUrl,
        "device_display_width" to deviceDisplayWidth,
        "device_display_height" to deviceDisplayHeight,
        "device_display_dpr" to deviceDisplayDpr,
        "user_agent" to userAgent,
        "session_start_date" to sessionStartDate,
        "session_start_time_iso" to sessionStartTimeIso,
        "player_height_pixels" to playerHeightPixels,
        "player_width_pixels" to playerWidthPixels,
        "player_autoplay" to playerAutoplay,
        "player_preload" to playerPreload,
        "player_software" to playerSoftware,
        "player_software_version" to playerSoftwareVersion,
        "imagekit_plugin" to imagekitPlugin,
        "imagekit_plugin_version" to imagekitPluginVersion,
        "custom_dimensions" to customDimensions,
        "webdriver" to webdriver,
    )
}

/** The optional event fields, by wire name. Values are `Double`, `String` or `null`. */
enum class EventField(val wire: String) {
    PREVIOUS_PLAYBACK_ID("previous_playback_id"),
    PREVIOUS_SESSION_ID("previous_session_id"),
    VIDEO_SOURCE_URL("video_source_url"),
    VIDEO_WIDTH_PIXELS("video_width_pixels"),
    VIDEO_HEIGHT_PIXELS("video_height_pixels"),
    VIDEO_TOTAL_DURATION_MS("video_total_duration_ms"),
    VIDEO_STARTUP_TIME_MS("video_startup_time_ms"),
    PAGE_LOAD_TIME_MS("page_load_time_ms"),
    PLAYER_STARTUP_TIME_MS("player_startup_time_ms"),
    PLAYBACK_TIME_INSTANT_MS("playback_time_instant_ms"),
    PLAYING_TIME_MS("playing_time_ms"),
    VIDEO_UPSCALE_PERCENTAGE("video_upscale_percentage"),
    VIDEO_DOWNSCALE_PERCENTAGE("video_downscale_percentage"),
    BITRATE("bitrate"),
    AUDIO_CODEC("audio_codec"),
    VIDEO_CODEC("video_codec"),
    FROM_POSITION_MS("from_position_ms"),
    TO_POSITION_MS("to_position_ms"),
    SEEK_TIME_MS("seek_time_ms"),
    REBUFFER_DURATION_MS("rebuffer_duration_ms"),
    ERROR_CODE("error_code"),
    ERROR_MESSAGE("error_message"),
    ERROR_CONTEXT("error_context"),
    PLAYED_DELTA_MS("played_delta_ms"),
    VIEW_END_REASON("view_end_reason"),
    NEW_VIDEO_SOURCE_URL("new_video_source_url"),
    NEXT_PLAYBACK_ID("next_playback_id"),
    ;

    companion object {
        internal val byWire: Map<String, EventField> = values().associateBy { it.wire }
    }
}

/**
 * `Partial<AnalyticsEvent>` with JS key presence: a field missing from the map is an absent key,
 * a field mapped to `null` is a key set to undefined.
 */
class AnalyticsEventFields(vararg fields: Pair<EventField, Any?>) {
    internal val values: MutableMap<EventField, Any?> = linkedMapOf(*fields)

    operator fun set(field: EventField, value: Any?) {
        values[field] = value
    }

    /** The value of a present key; `null` when absent or undefined. */
    operator fun get(field: EventField): Any? = values[field]
}

/**
 * One event as the state machine emits it. Fields map to the wire names (`EVENT_FIELDS_V1`);
 * empty strings and missing values are sent as null.
 */
class AnalyticsEvent internal constructor(
    val event: IKAnalyticsEventName,
    val eventId: String,
    val playbackId: String,
    /** Position of the event in its view, from 1. */
    val eventOrder: Int,
    val previousEvent: IKAnalyticsEventName?,
    val msFromPreviousEvent: Double,
) {
    private val fields = HashMap<EventField, Any?>()

    operator fun get(field: EventField): Any? = fields[field]

    val videoSourceUrl: String? get() = fields[EventField.VIDEO_SOURCE_URL] as String?
    val errorMessage: String? get() = fields[EventField.ERROR_MESSAGE] as String?
    val errorContext: String? get() = fields[EventField.ERROR_CONTEXT] as String?

    /** Object spread (`{ ...event, ...fields }`): every field present in `fields` overwrites, even with undefined. */
    internal fun apply(other: AnalyticsEventFields) {
        fields.putAll(other.values)
    }

    /** The value at a `EVENT_FIELDS_V1` position; `null` when undefined. */
    internal fun wireValue(field: String): Any? = when (field) {
        "event_order" -> eventOrder.toDouble()
        "event_id" -> eventId
        "event" -> event.wire
        "previous_event" -> previousEvent?.wire
        "ms_from_previous_event" -> msFromPreviousEvent
        "playback_id" -> playbackId
        else -> EventField.byWire[field]?.let { fields[it] }
    }

    override fun toString(): String {
        val shown = linkedMapOf<String, Any?>(
            "event" to event.wire,
            "event_order" to eventOrder,
            "previous_event" to previousEvent?.wire,
            "ms_from_previous_event" to msFromPreviousEvent,
            "playback_id" to playbackId,
        )
        for (field in EventField.values()) fields[field]?.let { shown[field.wire] = it }
        return shown.toString()
    }
}

enum class FlushReason(val wire: String) {
    INTERVAL("interval"),
    VISIBILITY_HIDDEN("visibility_hidden"),
    PAGEHIDE("pagehide"),
    MANUAL("manual"),
    DISPOSE("dispose"),
    SIZE_LIMIT("size_limit"),
    BUFFER_FULL("buffer_full"),
}

// JavaScript number semantics

/** `Math.round`: halves round up, toward +∞ (`kotlin.math.round` rounds them to even). */
fun jsRound(x: Double): Double {
    val f = floor(x)
    return if (x - f >= 0.5) f + 1 else f
}

/** `String(x)` for the numbers the core stores as text (whole ms). */
internal fun jsNumberString(x: Double): String {
    if (x.isFinite() && x == x.toLong().toDouble() && abs(x) < 1e15) return x.toLong().toString()
    return if (x.isNaN()) "NaN" else jsonNumberString(x)
}

/** `x || undefined` for a number: 0 and NaN are falsy. */
internal fun jsTruthyNumber(x: Double?): Double? {
    if (x == null || x == 0.0 || x.isNaN()) return null
    return x
}
