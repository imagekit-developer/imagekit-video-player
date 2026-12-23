package io.imagekit.videoanalytics.internal

import io.imagekit.videoanalytics.core.AnalyticsClock
import io.imagekit.videoanalytics.core.AnalyticsErrorInfo
import io.imagekit.videoanalytics.core.AnalyticsPlayer
import io.imagekit.videoanalytics.core.PlaybackSnapshot
import io.imagekit.videoanalytics.core.PlayerSignal
import io.imagekit.videoanalytics.core.PlayerUiContext
import io.imagekit.videoanalytics.core.computeScalePercentages
import io.imagekit.videoanalytics.core.jsonStringify
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_AUTO_TRANSITION
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_SEEK
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
import io.imagekit.videoanalytics.internal.PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_REPEAT
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_BUFFERING
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_ENDED
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_IDLE
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_READY
import io.imagekit.videoanalytics.internal.PlayerConstants.SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
import io.imagekit.videoanalytics.internal.PlayerConstants.SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT
import io.imagekit.videoanalytics.internal.PlayerConstants.SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE
import io.imagekit.videoanalytics.internal.PlayerConstants.TIME_UNSET

/** A width and height: dp for the player, pixels for the video. */
internal class Size2D(val width: Double, val height: Double)

/** Pauses the viewer did not ask for and that end on their own; scrubbing and unknown reasons are not pauses. */
private val pausingSuppressionReasons = setOf(
    SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
    SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE,
    SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT,
)

/** Playlist changed: the player swapped items rather than moving through the playlist. */
private const val MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED = 3

/**
 * Turns ExoPlayer-family callbacks into tracker signals. After every callback the player's state is
 * read again and compared with what the tracker was last told, so the order callbacks arrive in does
 * not matter.
 */
internal class PlayerSignals(
    private val bridge: PlayerBridge,
    private val clock: AnalyticsClock,
    private val density: Double,
    private val viewSizeDp: () -> Size2D?,
) : AnalyticsPlayer, PlayerEvents {
    override val software: String get() = bridge.software
    override val softwareVersion: String get() = bridge.softwareVersion

    private var listener: ((PlayerSignal) -> Unit)? = null

    /** Called after a signal that stops playback or ends a view, so a backgrounded app ships it at once. */
    var onPlaybackStopped: (() -> Unit)? = null
    var onReleased: (() -> Unit)? = null

    private var hasView = false

    /** What the tracker was last told: stopped (initially, after pause / ended / error) or playing. */
    private var reportedStopped = true

    /** `play` sent; `playing` follows once the player is `READY`. */
    private var playingPending = false
    private var waitingReported = false
    private var hasPlayedItem = false
    private var endedReported = false
    private var errorReported = false

    /** True while `start()` opens the current item's view: a player already playing then is a catch-up `play`. */
    private var attaching = false
    private var seeking = false

    // By media item index: renderers read the next item's formats before the transition.
    private val videoFormats = HashMap<Int, FormatInfo>()
    private val audioFormats = HashMap<Int, FormatInfo>()
    private var surfaceSize: Size2D? = null
    private var explicitSize: Size2D? = null

    fun setPlayerSize(widthDp: Double, heightDp: Double) {
        explicitSize = if (widthDp > 0 && heightDp > 0) Size2D(widthDp, heightDp) else null
    }

    fun emitPlayerReady() {
        listener?.invoke(PlayerSignal.PlayerReady)
    }

    /** Starts listening; the current item, if any, opens a view and the playback state is caught up. */
    fun start() {
        if (listener == null) return
        bridge.surfaceSizePx()?.let { onSurfaceSizeChanged(it[0], it[1]) }
        bridge.addListener(this)
        attaching = true
        bridge.currentMedia()?.let(::openView)
        attaching = false
    }

    private fun stop() {
        listener = null
        onPlaybackStopped = null
        onReleased = null
        bridge.removeListener()
    }

    // AnalyticsPlayer

    override fun subscribe(listener: (PlayerSignal) -> Unit): () -> Unit {
        this.listener = listener
        return { stop() }
    }

    override fun getUiContext(): PlayerUiContext {
        val size = playerSize() ?: return PlayerUiContext()
        return PlayerUiContext(width = size.width, height = size.height)
    }

    override fun getSnapshot(): PlaybackSnapshot {
        if (bridge.currentMedia() == null) return PlaybackSnapshot()
        val video = displayedVideoSize()
        val box = playerSize()
        val scale = computeScalePercentages(
            video?.width ?: 0.0,
            video?.height ?: 0.0,
            box?.width ?: 0.0,
            box?.height ?: 0.0,
        )
        val durationMs = bridge.durationMs()
        val index = bridge.currentMediaItemIndex()
        return PlaybackSnapshot(
            videoWidth = video?.width,
            videoHeight = video?.height,
            duration = if (durationMs == TIME_UNSET || durationMs < 0) null else durationMs / 1000.0,
            upscalePercentage = scale.videoUpscalePercentage,
            downscalePercentage = scale.videoDownscalePercentage,
            audioCodec = audioFormats[index]?.codecs,
            videoCodec = videoFormats[index]?.codecs,
        )
    }

    override fun getCurrentTime(): Double? =
        if (bridge.currentMedia() == null) null else bridge.currentPositionMs() / 1000.0

    override fun getPlaybackRate(): Double = bridge.playbackSpeed().toDouble()

    /** The rendition being decoded: the variant's `BANDWIDTH` for HLS, `bandwidth` for DASH, else the file's own. */
    override fun getBitrate(): Double? {
        val format = videoFormats[bridge.currentMediaItemIndex()] ?: return null
        val bitrate = listOf(format.bitrate, format.averageBitrate, format.peakBitrate).firstOrNull { it > 0 }
        return bitrate?.toDouble()
    }

    override fun resetSourceState() {
        val index = bridge.currentMediaItemIndex()
        videoFormats.keys.retainAll(setOf(index))
        audioFormats.keys.retainAll(setOf(index))
    }

    // PlayerEvents

    override fun onPlaybackStateChanged() {
        reconcile()
    }

    override fun onMediaItemTransition(media: MediaInfo?, reason: Int) {
        if (listener == null || media == null) return
        // A loop is reported by its discontinuity, as a seek back to the start.
        if (reason == MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        if (reason == MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
            videoFormats.clear()
            audioFormats.clear()
        }
        openView(media)
    }

    override fun onPositionDiscontinuity(reason: Int, oldPositionMs: Long, oldItemIndex: Int, newItemIndex: Int) {
        if (listener == null || !hasView) return
        // Moving to another item is a new view, opened by the media item transition that follows.
        if (oldItemIndex != newItemIndex) return
        when (reason) {
            DISCONTINUITY_REASON_SEEK, DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> {
                if (seeking && reason == DISCONTINUITY_REASON_SEEK_ADJUSTMENT) return
                seeking = true
                emit(PlayerSignal.Seeking(fromTime = oldPositionMs / 1000.0))
                // A seek inside the buffer may never leave READY; settle it once this callback batch is done.
                clock.schedule({ reconcile() }, 0.0)
            }
            DISCONTINUITY_REASON_AUTO_TRANSITION -> {
                // Repeat of the same item, as the web player's `loop` (seeking + seeked to the start).
                emit(PlayerSignal.Seeking(fromTime = oldPositionMs / 1000.0))
                emit(PlayerSignal.Seeked)
            }
        }
    }

    override fun onPlayerError(error: PlayerErrorDetails) {
        if (listener == null || !hasView || errorReported) return
        errorReported = true
        seeking = false
        reportStopped(PlayerSignal.Error(playerErrorInfo(error, bridge.currentPositionMs())))
    }

    override fun onVideoInputFormatChanged(format: FormatInfo, itemIndex: Int) {
        val previous = videoFormats.put(itemIndex, format)
        if (listener == null || !hasView || itemIndex != bridge.currentMediaItemIndex()) return
        if (previous == null || previous.width <= 0) return
        val changed = previous.width != format.width || previous.height != format.height || previous.bitrate != format.bitrate
        if (changed) emit(PlayerSignal.RenditionChange)
    }

    override fun onAudioInputFormatChanged(format: FormatInfo, itemIndex: Int) {
        audioFormats[itemIndex] = format
    }

    /** 0 × 0 means the surface was detached (release, backgrounding), not resized: the last size still describes the view. */
    override fun onSurfaceSizeChanged(widthPx: Int, heightPx: Int) {
        if (widthPx > 0 && heightPx > 0) surfaceSize = Size2D(widthPx / density, heightPx / density)
    }

    override fun onPlayerReleased() {
        onReleased?.invoke()
    }

    // Signals

    private fun emit(signal: PlayerSignal) {
        val listener = listener ?: return
        listener(signal)
        if (signal is PlayerSignal.Pause || signal is PlayerSignal.Ended ||
            signal is PlayerSignal.Error || signal is PlayerSignal.LoadStart
        ) {
            onPlaybackStopped?.invoke()
        }
    }

    private fun openView(media: MediaInfo) {
        hasView = true
        reportedStopped = true
        playingPending = false
        waitingReported = false
        hasPlayedItem = false
        endedReported = false
        errorReported = false
        seeking = false
        emit(PlayerSignal.LoadStart(media.uri))
        reconcile()
    }

    private fun reportPlay() {
        reportedStopped = false
        playingPending = true
        emit(PlayerSignal.Play(catchUp = attaching))
    }

    private fun reportStopped(signal: PlayerSignal) {
        reportedStopped = true
        playingPending = false
        waitingReported = false
        emit(signal)
    }

    private fun reconcile() {
        if (listener == null || !hasView) return
        val state = bridge.playbackState()
        if (errorReported) {
            // `prepare()` after an error retries the item: a new view.
            if (state == STATE_BUFFERING || state == STATE_READY) bridge.currentMedia()?.let(::openView)
            return
        }
        if (seeking) {
            // IDLE: `stop()` mid-seek. The player cannot land until it is prepared again, so the seek ends here.
            if (state != STATE_READY && state != STATE_ENDED && state != STATE_IDLE) return
            seeking = false
            emit(PlayerSignal.Seeked)
        }
        if (state == STATE_ENDED) {
            if (!endedReported) {
                endedReported = true
                reportStopped(PlayerSignal.Ended)
            }
            return
        }
        endedReported = false

        val suppressed = bridge.playbackSuppressionReason() in pausingSuppressionReasons
        val wantsPlay = bridge.playWhenReady() && !suppressed && (state == STATE_BUFFERING || state == STATE_READY)
        if (wantsPlay && reportedStopped) {
            reportPlay()
        } else if (!wantsPlay && !reportedStopped) {
            reportStopped(PlayerSignal.Pause)
        }
        if (reportedStopped) return

        if (state == STATE_READY && playingPending) {
            playingPending = false
            waitingReported = false
            hasPlayedItem = true
            emit(PlayerSignal.Playing)
        } else if (state == STATE_BUFFERING && hasPlayedItem && !playingPending && !waitingReported) {
            // Startup buffering is video startup, not a stall.
            waitingReported = true
            playingPending = true
            emit(PlayerSignal.Waiting)
        }
    }

    // Sizes

    private fun playerSize(): Size2D? = explicitSize ?: viewSizeDp() ?: surfaceSize

    /** As shown: pixel aspect ratio applied, and turned when the renderer leaves the rotation to the surface. */
    private fun displayedVideoSize(): Size2D? {
        val size = bridge.videoSize()
        if (size.width > 0 && size.height > 0) {
            val ratio = if (size.pixelWidthHeightRatio > 0) size.pixelWidthHeightRatio.toDouble() else 1.0
            val width = Math.round(size.width * ratio).toDouble()
            val height = size.height.toDouble()
            val turned = size.unappliedRotationDegrees == 90 || size.unappliedRotationDegrees == 270
            return if (turned) Size2D(height, width) else Size2D(width, height)
        }
        val format = videoFormats[bridge.currentMediaItemIndex()] ?: return null
        if (format.width <= 0 || format.height <= 0) return null
        return Size2D(format.width.toDouble(), format.height.toDouble())
    }
}

/** Context keys as on iOS, sorted: `http_status`, `playhead_ms`, `url`. */
internal fun playerErrorInfo(error: PlayerErrorDetails, playheadMs: Long?): AnalyticsErrorInfo {
    val context = sortedMapOf<String, Any?>()
    error.httpStatus?.let { context["http_status"] = it }
    if (playheadMs != null && playheadMs >= 0) context["playhead_ms"] = playheadMs
    error.url?.let { context["url"] = it }
    return AnalyticsErrorInfo(
        code = error.codeName.ifEmpty { "UNKNOWN" },
        message = error.message,
        context = jsonStringify(context),
    )
}
