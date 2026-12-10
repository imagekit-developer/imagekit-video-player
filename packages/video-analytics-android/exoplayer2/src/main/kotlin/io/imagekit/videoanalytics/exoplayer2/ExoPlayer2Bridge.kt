package io.imagekit.videoanalytics.exoplayer2

import android.os.Looper
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.analytics.AnalyticsListener
import com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime
import com.google.android.exoplayer2.decoder.DecoderReuseEvaluation
import com.google.android.exoplayer2.upstream.HttpDataSource
import io.imagekit.videoanalytics.internal.FormatInfo
import io.imagekit.videoanalytics.internal.MediaInfo
import io.imagekit.videoanalytics.internal.PlayerBridge
import io.imagekit.videoanalytics.internal.PlayerErrorDetails
import io.imagekit.videoanalytics.internal.PlayerEvents
import io.imagekit.videoanalytics.internal.VideoSizeInfo

/** Forwards ExoPlayer 2 to the shared adapter. Keep in step with the Media3 binding, which differs only in packages. */
internal class ExoPlayer2Bridge(private val player: ExoPlayer) : PlayerBridge {
    override val software = "ExoPlayer"
    override val softwareVersion = libraryVersion("com.google.android.exoplayer2.ExoPlayerLibraryInfo")
    override val applicationLooper: Looper get() = player.applicationLooper

    private var listener: AnalyticsListener? = null

    override fun playWhenReady() = player.playWhenReady
    override fun playbackState() = player.playbackState
    override fun playbackSuppressionReason() = player.playbackSuppressionReason
    override fun currentPositionMs() = player.currentPosition
    override fun durationMs() = player.duration
    override fun playbackSpeed() = player.playbackParameters.speed
    override fun currentMediaItemIndex() = player.currentMediaItemIndex
    override fun currentMedia() = player.currentMediaItem?.let(::mediaInfo)

    override fun videoSize(): VideoSizeInfo {
        val size = player.videoSize
        return VideoSizeInfo(size.width, size.height, size.unappliedRotationDegrees, size.pixelWidthHeightRatio)
    }

    override fun surfaceSizePx(): IntArray? = surfaceSizeByReflection(player)

    override fun addListener(events: PlayerEvents) {
        val listener = Listener(events)
        this.listener = listener
        player.addAnalyticsListener(listener)
    }

    override fun removeListener() {
        listener?.let(player::removeAnalyticsListener)
        listener = null
    }

    private class Listener(private val events: PlayerEvents) : AnalyticsListener {
        override fun onPlayWhenReadyChanged(eventTime: EventTime, playWhenReady: Boolean, reason: Int) {
            events.onPlaybackStateChanged()
        }

        override fun onPlaybackStateChanged(eventTime: EventTime, state: Int) {
            events.onPlaybackStateChanged()
        }

        override fun onPlaybackSuppressionReasonChanged(eventTime: EventTime, playbackSuppressionReason: Int) {
            events.onPlaybackStateChanged()
        }

        override fun onMediaItemTransition(eventTime: EventTime, mediaItem: MediaItem?, reason: Int) {
            events.onMediaItemTransition(mediaItem?.let(::mediaInfo), reason)
        }

        override fun onPositionDiscontinuity(
            eventTime: EventTime,
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            events.onPositionDiscontinuity(reason, oldPosition.positionMs, oldPosition.mediaItemIndex, newPosition.mediaItemIndex)
        }

        override fun onPlayerError(eventTime: EventTime, error: PlaybackException) {
            events.onPlayerError(errorDetails(error))
        }

        override fun onVideoInputFormatChanged(eventTime: EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            events.onVideoInputFormatChanged(formatInfo(format), eventTime.windowIndex)
        }

        override fun onAudioInputFormatChanged(eventTime: EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            events.onAudioInputFormatChanged(formatInfo(format), eventTime.windowIndex)
        }

        override fun onSurfaceSizeChanged(eventTime: EventTime, width: Int, height: Int) {
            events.onSurfaceSizeChanged(width, height)
        }

        override fun onPlayerReleased(eventTime: EventTime) {
            events.onPlayerReleased()
        }
    }
}

private fun mediaInfo(item: MediaItem) = MediaInfo(item.localConfiguration?.uri?.toString() ?: "", item.mediaId)

private fun formatInfo(format: Format) =
    FormatInfo(format.width, format.height, format.bitrate, format.averageBitrate, format.peakBitrate, format.codecs)

/** The HTTP status and URL come from the first HTTP failure in the cause chain. */
internal fun errorDetails(error: PlaybackException): PlayerErrorDetails {
    var httpStatus: Int? = null
    var url: String? = null
    var cause: Throwable? = error
    var depth = 0
    while (cause != null && depth < 16) {
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            httpStatus = cause.responseCode
            url = cause.dataSpec.uri.toString()
            break
        }
        if (cause is HttpDataSource.HttpDataSourceException && url == null) url = cause.dataSpec.uri.toString()
        cause = cause.cause
        depth++
    }
    return PlayerErrorDetails(error.errorCodeName, error.message, httpStatus, url)
}

/**
 * Read at runtime: the `VERSION` constant would be inlined at compile time as the version we build against.
 * `""` when the app's minifier removed it.
 */
private fun libraryVersion(className: String): String =
    try {
        Class.forName(className).getField("VERSION").get(null) as? String ?: ""
    } catch (e: Exception) {
        ""
    }

/** `Player.getSurfaceSize()` exists from 2.18; we compile against 2.17. */
private fun surfaceSizeByReflection(player: Any): IntArray? =
    try {
        val size = player.javaClass.getMethod("getSurfaceSize").invoke(player)
        if (size == null) {
            null
        } else {
            val width = size.javaClass.getMethod("getWidth").invoke(size) as Int
            val height = size.javaClass.getMethod("getHeight").invoke(size) as Int
            if (width > 0 && height > 0) intArrayOf(width, height) else null
        }
    } catch (e: Exception) {
        null
    }
