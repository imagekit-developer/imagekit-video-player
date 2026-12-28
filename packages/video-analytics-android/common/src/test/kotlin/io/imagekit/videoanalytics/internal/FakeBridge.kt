package io.imagekit.videoanalytics.internal

import android.os.Looper
import io.imagekit.videoanalytics.core.AnalyticsClock

/** A player whose state the test sets, then announces with the matching [PlayerEvents] call. */
internal class FakeBridge(private val looper: () -> Looper = { error("no looper in this test") }) : PlayerBridge {
    override val software = "ExoPlayer"
    override val softwareVersion = "2.17.0"
    override val applicationLooper: Looper get() = looper()

    var playWhenReady = false
    var state = PlayerConstants.STATE_IDLE
    var suppression = 0
    var positionMs = 0L
    var durationMs = PlayerConstants.TIME_UNSET
    var speed = 1f
    var itemIndex = 0
    var media: MediaInfo? = null
    var videoSize = VideoSizeInfo(0, 0, 0, 1f)
    var surfaceSize: IntArray? = null
    var events: PlayerEvents? = null
    var removeCount = 0

    override fun playWhenReady() = playWhenReady
    override fun playbackState() = state
    override fun playbackSuppressionReason() = suppression
    override fun currentPositionMs() = positionMs
    override fun durationMs() = durationMs
    override fun playbackSpeed() = speed
    override fun currentMediaItemIndex() = itemIndex
    override fun currentMedia() = media
    override fun videoSize() = videoSize
    override fun surfaceSizePx() = surfaceSize

    override fun addListener(events: PlayerEvents) {
        this.events = events
    }

    override fun removeListener() {
        events = null
        removeCount++
    }

    fun setState(playWhenReady: Boolean = this.playWhenReady, state: Int = this.state, suppression: Int = this.suppression) {
        this.playWhenReady = playWhenReady
        this.state = state
        this.suppression = suppression
        events?.onPlaybackStateChanged()
    }
}

/** Runs scheduled work only when the test says so. */
internal class ManualClock : AnalyticsClock {
    var nowMs = 0.0
    private val pending = ArrayList<Pair<Double, () -> Unit>>()

    override fun now() = 1_767_225_600_000.0 + nowMs
    override fun monotonicNow() = nowMs

    override fun schedule(fn: () -> Unit, delayMs: Double): () -> Unit {
        val entry = (nowMs + delayMs) to fn
        pending.add(entry)
        return { pending.remove(entry) }
    }

    /** Runs what is due within `ms`, in order. */
    fun advance(ms: Double = 0.0) {
        val until = nowMs + ms
        while (true) {
            val next = pending.filter { it.first <= until }.minByOrNull { it.first } ?: break
            pending.remove(next)
            nowMs = maxOf(nowMs, next.first)
            next.second()
        }
        nowMs = until
    }
}
