package io.imagekit.videoanalytics.core

/** Allowance over the playback rate for tick jitter and playheads that update in steps. */
private const val RATE_TOLERANCE = 1.5

/**
 * Counts content played (`playing_time_ms`): how far the playhead moved between ticks while
 * counting. A move faster than the playback rate allows is a jump, not watching, and is skipped.
 * No player or platform access: callers feed it playheads and monotonic times, in ms.
 */
class PlayedTimeCounter(private val maxEstimateMs: Double) {
    var total = 0.0
        private set

    /** Latest known playhead. */
    var position = 0.0
    private var reported = 0.0
    private var counting = false
    private var lastMoveAt = 0.0
    private var rate = 1.0

    val isCounting: Boolean get() = counting

    fun start(playheadMs: Double, now: Double, rate: Double) {
        if (counting) return
        counting = true
        position = playheadMs
        lastMoveAt = now
        this.rate = rate
    }

    fun tick(playheadMs: Double, now: Double, rate: Double) {
        if (!counting) return
        val moved = playheadMs - position
        // Unchanged: wait for the playhead to move, so a stepped playhead is judged over its whole step.
        if (moved == 0.0) return
        val maxMove = (now - lastMoveAt) * maxOf(rate, this.rate) * RATE_TOLERANCE
        if (moved > 0 && moved <= maxMove) total += moved
        position = playheadMs
        lastMoveAt = now
        this.rate = rate
    }

    fun stop(playheadMs: Double, now: Double, rate: Double) {
        tick(playheadMs, now, rate)
        counting = false
    }

    /**
     * Stops counting at a seek and returns the position it left from. With `fromMs` (known to the
     * player), counting stops there. Otherwise the player already reports the target, so the time
     * played since the playhead last moved is estimated at the last rate; a playhead that has not
     * moved for longer than `maxEstimateMs` was not playing, so nothing is added.
     */
    fun seek(now: Double, fromMs: Double? = null): Double {
        if (fromMs != null) {
            if (counting) stop(fromMs, now, rate) else position = fromMs
        } else if (counting) {
            val sinceMove = now - lastMoveAt
            val played = if (sinceMove <= maxEstimateMs) jsRound(sinceMove * rate) else 0.0
            total += played
            position += played
            counting = false
        }
        return position
    }

    /** Time counted since the last call: the `played_delta_ms` of the next row. */
    fun takeUnreported(): Double {
        val delta = total - reported
        reported = total
        return delta
    }

    val hasUnreported: Boolean get() = total > reported

    fun resetTotal() {
        total = 0.0
        reported = 0.0
    }
}
