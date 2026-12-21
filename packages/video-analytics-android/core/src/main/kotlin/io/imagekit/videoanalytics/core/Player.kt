package io.imagekit.videoanalytics.core

data class AnalyticsErrorInfo(
    val code: String,
    val message: String? = null,
    val context: String? = null,
)

sealed class PlayerSignal {
    object PlayerReady : PlayerSignal()

    /**
     * `sourceUrl` is the URL being played, reported on every row. `sourceKey` identifies the source
     * the app asked for; a new view is a video change when it differs. Defaults to `sourceUrl`.
     */
    data class LoadStart(val sourceUrl: String, val sourceKey: String? = null) : PlayerSignal()
    /**
     * `catchUp`: the player was already playing when the binding attached, so the play request was
     * missed and video startup is not measured.
     */
    data class Play(val catchUp: Boolean = false) : PlayerSignal()
    object Playing : PlayerSignal()
    object Pause : PlayerSignal()
    object Timeupdate : PlayerSignal()

    /**
     * `fromTime`: where the seek left from, in seconds. Send it when the jump is only noticed after the
     * playhead moved; without it the tracker estimates it from the last playhead it saw.
     */
    data class Seeking(val fromTime: Double? = null) : PlayerSignal()
    object Seeked : PlayerSignal()
    object Waiting : PlayerSignal()

    /** A different rendition is on screen (e.g. the decoded frame size changed). */
    object RenditionChange : PlayerSignal()
    object Ended : PlayerSignal()
    data class Error(val error: AnalyticsErrorInfo) : PlayerSignal()
    object Dispose : PlayerSignal()
}

/** Point-in-time playback readings. Times are in seconds, as players report them. */
data class PlaybackSnapshot(
    val videoWidth: Double? = null,
    val videoHeight: Double? = null,
    val duration: Double? = null,
    val upscalePercentage: Double? = null,
    val downscalePercentage: Double? = null,
    val audioCodec: String? = null,
    val videoCodec: String? = null,
)

/** Rendered player box (not the video resolution) and startup settings. */
data class PlayerUiContext(
    val width: Double? = null,
    val height: Double? = null,
    val autoplay: Boolean? = null,
    val preload: String? = null,
)

/**
 * Binding between one concrete player (ExoPlayer, Media3 …) and the tracker. Signals must already be
 * de-noised: no pause emitted while seeking. Forward every `seeking` of a drag; the tracker counts
 * them as one seek, timed from the last. Called on one thread only.
 */
interface AnalyticsPlayer {
    val software: String
    val softwareVersion: String
    fun subscribe(listener: (PlayerSignal) -> Unit): () -> Unit
    fun getUiContext(): PlayerUiContext
    fun getSnapshot(): PlaybackSnapshot
    fun getCurrentTime(): Double?

    /** Playback speed, 1 = normal. */
    fun getPlaybackRate(): Double?

    /** Bits per second of the rendition on screen, which can lag the one being downloaded. */
    fun getBitrate(): Double?

    /** Drop per-source detections (codecs, bitrate) because a new source is loading. */
    fun resetSourceState()
}
