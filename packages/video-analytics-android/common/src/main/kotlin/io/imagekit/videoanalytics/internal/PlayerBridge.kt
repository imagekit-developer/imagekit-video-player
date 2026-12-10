package io.imagekit.videoanalytics.internal

import android.os.Looper
import io.imagekit.videoanalytics.InternalImageKitApi

/**
 * One ExoPlayer-family player as seen by the shared adapter. ExoPlayer 2 and Media3 have the same API in
 * different packages; each binding implements this and forwards its listener callbacks to [PlayerEvents],
 * so all adapter logic lives here once. Constants use the values both libraries share (`Player.STATE_*`,
 * `Player.DISCONTINUITY_REASON_*`, …). Read on the player's application thread only.
 */
@InternalImageKitApi
interface PlayerBridge {
    /** `ExoPlayer` or `Media3`. */
    val software: String
    val softwareVersion: String
    val applicationLooper: Looper

    fun playWhenReady(): Boolean
    fun playbackState(): Int
    fun playbackSuppressionReason(): Int
    fun currentPositionMs(): Long

    /** `C.TIME_UNSET` when unknown. */
    fun durationMs(): Long
    fun playbackSpeed(): Float
    fun currentMediaItemIndex(): Int
    fun currentMedia(): MediaInfo?
    fun videoSize(): VideoSizeInfo

    /** `null` where the player cannot tell (ExoPlayer 2.17 has no `getSurfaceSize()`). */
    fun surfaceSizePx(): IntArray?

    fun addListener(events: PlayerEvents)
    fun removeListener()
}

/** Callbacks from the player, forwarded as they arrive. */
@InternalImageKitApi
interface PlayerEvents {
    /** `playWhenReady`, playback state or suppression reason changed. */
    fun onPlaybackStateChanged()
    fun onMediaItemTransition(media: MediaInfo?, reason: Int)

    /** `oldPositionMs` and the media item indices come from the discontinuity's old and new positions. */
    fun onPositionDiscontinuity(reason: Int, oldPositionMs: Long, oldItemIndex: Int, newItemIndex: Int)
    fun onPlayerError(error: PlayerErrorDetails)

    /** `itemIndex`: the media item the format belongs to (`EventTime.windowIndex`), as renderers read ahead. */
    fun onVideoInputFormatChanged(format: FormatInfo, itemIndex: Int)
    fun onAudioInputFormatChanged(format: FormatInfo, itemIndex: Int)
    fun onSurfaceSizeChanged(widthPx: Int, heightPx: Int)
    fun onPlayerReleased()
}

/** `mediaId` is `""` when the app set none, as `MediaItem.DEFAULT_MEDIA_ID`. */
@InternalImageKitApi
class MediaInfo(val uri: String, val mediaId: String)

/** `Format` fields; ints use `Format.NO_VALUE` (-1) when unknown. */
@InternalImageKitApi
class FormatInfo(
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val averageBitrate: Int,
    val peakBitrate: Int,
    val codecs: String?,
)

@InternalImageKitApi
class VideoSizeInfo(
    val width: Int,
    val height: Int,
    val unappliedRotationDegrees: Int,
    val pixelWidthHeightRatio: Float,
)

/** From `PlaybackException`: `getErrorCodeName()`, the message, and from its cause chain the HTTP status and URL. */
@InternalImageKitApi
class PlayerErrorDetails(
    val codeName: String,
    val message: String?,
    val httpStatus: Int?,
    val url: String?,
)

/** Values shared by ExoPlayer 2 and Media3. */
@InternalImageKitApi
object PlayerConstants {
    const val STATE_IDLE = 1
    const val STATE_BUFFERING = 2
    const val STATE_READY = 3
    const val STATE_ENDED = 4

    const val DISCONTINUITY_REASON_AUTO_TRANSITION = 0
    const val DISCONTINUITY_REASON_SEEK = 1
    const val DISCONTINUITY_REASON_SEEK_ADJUSTMENT = 2

    const val MEDIA_ITEM_TRANSITION_REASON_REPEAT = 0

    const val SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS = 1
    const val SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE = 2
    const val SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT = 3

    /** `C.TIME_UNSET` */
    const val TIME_UNSET = Long.MIN_VALUE + 1
}
