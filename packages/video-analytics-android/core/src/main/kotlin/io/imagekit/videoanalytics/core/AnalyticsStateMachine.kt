// Strict playback/session/view state machine for analytics.
// Prevents invalid or duplicate events; computes timing and ordering.
package io.imagekit.videoanalytics.core

import io.imagekit.videoanalytics.core.EventField.BITRATE
import io.imagekit.videoanalytics.core.EventField.ERROR_CODE
import io.imagekit.videoanalytics.core.EventField.ERROR_CONTEXT
import io.imagekit.videoanalytics.core.EventField.ERROR_MESSAGE
import io.imagekit.videoanalytics.core.EventField.FROM_POSITION_MS
import io.imagekit.videoanalytics.core.EventField.NEW_VIDEO_SOURCE_URL
import io.imagekit.videoanalytics.core.EventField.NEXT_PLAYBACK_ID
import io.imagekit.videoanalytics.core.EventField.PAGE_LOAD_TIME_MS
import io.imagekit.videoanalytics.core.EventField.PLAYBACK_TIME_INSTANT_MS
import io.imagekit.videoanalytics.core.EventField.PLAYED_DELTA_MS
import io.imagekit.videoanalytics.core.EventField.PLAYER_STARTUP_TIME_MS
import io.imagekit.videoanalytics.core.EventField.PLAYING_TIME_MS
import io.imagekit.videoanalytics.core.EventField.PREVIOUS_PLAYBACK_ID
import io.imagekit.videoanalytics.core.EventField.PREVIOUS_SESSION_ID
import io.imagekit.videoanalytics.core.EventField.REBUFFER_DURATION_MS
import io.imagekit.videoanalytics.core.EventField.SEEK_TIME_MS
import io.imagekit.videoanalytics.core.EventField.TO_POSITION_MS
import io.imagekit.videoanalytics.core.EventField.VIDEO_SOURCE_URL
import io.imagekit.videoanalytics.core.EventField.VIDEO_STARTUP_TIME_MS
import io.imagekit.videoanalytics.core.EventField.VIEW_END_REASON

sealed class AnalyticsSignal {
    object SessionInit : AnalyticsSignal()
    class SessionRotated(val previousSessionId: String, val videoSourceUrl: String?) : AnalyticsSignal()
    class PlayerReady(val playerStartupTimeMs: Double, val pageLoadTimeMs: Double?) : AnalyticsSignal()
    class LoadStart(val videoSourceUrl: String, val previousVideoSourceUrl: String?, val isVideoChange: Boolean) :
        AnalyticsSignal()
    class Play(val catchUp: Boolean) : AnalyticsSignal()
    object Playing : AnalyticsSignal()
    object Pause : AnalyticsSignal()
    class Timeupdate(val playbackTimeMs: Double, val playingTimeMs: Double, val playedDeltaMs: Double, val bitrate: Double?) :
        AnalyticsSignal()
    class Seeking(val fromPositionMs: Double) : AnalyticsSignal()
    class Seeked(val toPositionMs: Double) : AnalyticsSignal()
    object Waiting : AnalyticsSignal()
    object RebufferCheck : AnalyticsSignal()
    class Renditionchange(val bitrate: Double?) : AnalyticsSignal()
    object Ended : AnalyticsSignal()
    class Error(val errorCode: String, val errorMessage: String?, val errorContext: String?) : AnalyticsSignal()
    class ReportError(val errorCode: String, val errorMessage: String?, val errorContext: String?) : AnalyticsSignal()
    object Dispose : AnalyticsSignal()
    object PageHide : AnalyticsSignal()
    object PageSuspend : AnalyticsSignal()

    /** Signals that may still act once the current view has sent its `viewend`; every other one is dropped. */
    internal val actsAfterViewEnd: Boolean
        get() = this is SessionInit || this is SessionRotated || this is PlayerReady || this is LoadStart ||
            this is Dispose || this is PageHide
}

private enum class PlaybackPhase {
    IDLE, // no view yet
    VIEW_OPEN, // viewinit emitted, waiting for play
    PLAY_REQUESTED, // play emitted
    PLAYING, // actively playing
    PAUSED,
    SEEKING,
    BUFFERING, // rebuffer open
    ENDED,
    ERRORED,
    DISPOSED,
}

class AnalyticsStateMachineCallbacks(
    val onSessionInit: () -> Unit,
    val onEvent: (AnalyticsEvent) -> Unit,
)

class AnalyticsStateMachineIds(
    val eventId: () -> String,
    val playbackId: () -> String,
)

class AnalyticsStateMachine(
    private val callbacks: AnalyticsStateMachineCallbacks,
    private val ids: AnalyticsStateMachineIds,
    private val monotonicNow: () -> Double,
) {
    private var sessionInitialized = false
    private var playerReady = false
    private var phase = PlaybackPhase.IDLE

    // Stamped on every event. Before the first view it is the id that view will get, so
    // `sessioninit` and `playerready` carry it.
    private var playbackId: String = ids.playbackId()
    private var hasView = false
    private var hasLoadedSource = false
    private var hasEmittedViewStarted = false

    // Guards against a duplicate viewend for the same view (e.g. page_hide then dispose).
    private var viewEndEmitted = false
    private var rebufferOpen = false
    private var rebufferReported = false
    private var rebufferStartMonotonic = 0.0
    private var seekOpen = false
    private var seekStartMonotonic = 0.0
    private var phaseBeforeSeek: PlaybackPhase? = null

    // Video startup is measured from the view's last `play`, or from its `load_start` if it has none;
    // null after a catch-up `play` (unmeasured).
    private var playStartMonotonic: Double? = null
    private var lastEventMonotonic = 0.0
    private var lastEventName: IKAnalyticsEventName? = null
    private var eventOrder = 0

    // Predecessor links stamped onto every event of the active view.
    //   - cold start:                    both null
    //   - videochange continuation:      previousPlaybackId set, previousSessionId null
    //   - 60-min-idle warm resume:       both set
    // Cleared when the next cold view opens; re-set when videochange / rotation occurs.
    private var previousPlaybackId: String? = null
    private var previousSessionId: String? = null

    fun dispatch(signal: AnalyticsSignal, captureContext: (() -> AnalyticsEventFields)? = null) {
        val now = monotonicNow()
        val ctx = captureContext?.invoke() ?: AnalyticsEventFields()

        fun emit(event: IKAnalyticsEventName, payload: AnalyticsEventFields = AnalyticsEventFields()) {
            // `lastEventMonotonic` 0 is read as "no previous event", as the TS truthiness check does.
            val msFromPrev =
                if (lastEventMonotonic != 0.0 && !lastEventMonotonic.isNaN()) jsRound(now - lastEventMonotonic) else 0.0
            eventOrder += 1
            val eventId = ids.eventId()
            // Stamp predecessor links on every event of a non-cold-start view so the
            // server-side row carries them (they travel in the per-event wire row,
            // not the batch context). Empty strings are skipped — only set when known.
            val linkStamp = AnalyticsEventFields()
            previousPlaybackId?.takeIf { it.isNotEmpty() }?.let { linkStamp[PREVIOUS_PLAYBACK_ID] = it }
            previousSessionId?.takeIf { it.isNotEmpty() }?.let { linkStamp[PREVIOUS_SESSION_ID] = it }
            val analyticsEvent = AnalyticsEvent(event, eventId, playbackId, eventOrder, lastEventName, msFromPrev)
            analyticsEvent.apply(linkStamp)
            analyticsEvent.apply(ctx)
            analyticsEvent.apply(payload)
            callbacks.onEvent(analyticsEvent)
            lastEventMonotonic = now
            lastEventName = event
        }

        // A stall is reported only once it has lasted `ANALYTICS_MIN_REBUFFER_MS`.
        fun reportRebufferStart() {
            if (!rebufferOpen || rebufferReported) return
            if (now - rebufferStartMonotonic < ANALYTICS_MIN_REBUFFER_MS) return
            rebufferReported = true
            emit(IKAnalyticsEventName.REBUFFERSTART)
        }

        // A stall also ends when the viewer pauses or seeks, or the view ends. Left open,
        // it would never be reported and would hide every later stall in the view.
        fun closeOpenRebuffer() {
            reportRebufferStart()
            if (!rebufferOpen) return
            rebufferOpen = false
            if (rebufferReported) {
                emit(IKAnalyticsEventName.REBUFFEREND, AnalyticsEventFields(REBUFFER_DURATION_MS to jsRound(now - rebufferStartMonotonic)))
            }
        }

        if (viewEndEmitted && !signal.actsAfterViewEnd) return

        when (signal) {
            is AnalyticsSignal.SessionInit -> {
                if (sessionInitialized) return
                sessionInitialized = true
                callbacks.onSessionInit()
                emit(IKAnalyticsEventName.SESSIONINIT)
            }

            is AnalyticsSignal.SessionRotated -> {
                // Inactivity timeout elapsed. We close the prior view, re-emit sessioninit,
                // and open a fresh warm-resume view. The tracker defers flipping to the new
                // session_id until onSessionInit (below), so the closing viewend keeps the
                // OLD view's identity. `playerready` is NOT re-emitted (player instance is still alive).
                val oldPlaybackId = if (hasView) playbackId else null
                if (hasView && phase != PlaybackPhase.ERRORED && phase != PlaybackPhase.DISPOSED) {
                    // Emit a viewend on the OLD view BEFORE flipping predecessor links. We
                    // do not want this viewend to carry the new view's predecessor stamps.
                    // It keeps the live ctx (playhead/playing_time) captured for the old view.
                    closeOpenRebuffer()
                    emit(IKAnalyticsEventName.VIEWEND, AnalyticsEventFields(VIEW_END_REASON to ViewEndReason.SESSIONROTATE.wire))
                }
                sessionInitialized = true
                callbacks.onSessionInit()
                // Open the new view BEFORE emitting sessioninit so that eventOrder is reset to 0
                // first — giving sessioninit order=1, viewinit order=2, etc.
                openView(ids.playbackId())
                // New view starts fresh: override the captured ctx playhead with 0 so these
                // events don't inherit the old view's position.
                emit(IKAnalyticsEventName.SESSIONINIT, AnalyticsEventFields(PLAYBACK_TIME_INSTANT_MS to 0.0, PLAYING_TIME_MS to 0.0))
                previousPlaybackId = oldPlaybackId
                previousSessionId = signal.previousSessionId.ifEmpty { null }
                val viewInit = AnalyticsEventFields(PLAYBACK_TIME_INSTANT_MS to 0.0, PLAYING_TIME_MS to 0.0)
                signal.videoSourceUrl?.takeIf { it.isNotEmpty() }?.let { viewInit[VIDEO_SOURCE_URL] = it }
                emit(IKAnalyticsEventName.VIEWINIT, viewInit)
            }

            is AnalyticsSignal.PlayerReady -> {
                if (playerReady) return
                playerReady = true
                emit(
                    IKAnalyticsEventName.PLAYERREADY,
                    AnalyticsEventFields(
                        PAGE_LOAD_TIME_MS to (signal.pageLoadTimeMs ?: 0.0),
                        PLAYER_STARTUP_TIME_MS to signal.playerStartupTimeMs,
                    ),
                )
            }

            is AnalyticsSignal.LoadStart -> {
                if (phase == PlaybackPhase.DISPOSED) return
                val oldPlaybackId = if (hasView) playbackId else null
                // The first source takes the id `sessioninit` already carries.
                val newPlaybackId = if (hasLoadedSource) ids.playbackId() else playbackId
                hasLoadedSource = true
                val isLinkedChange = signal.isVideoChange && !oldPlaybackId.isNullOrEmpty()
                if (isLinkedChange) {
                    if (phase != PlaybackPhase.ERRORED) {
                        closeOpenRebuffer()
                        emit(
                            IKAnalyticsEventName.VIEWEND,
                            AnalyticsEventFields(
                                VIDEO_SOURCE_URL to signal.previousVideoSourceUrl,
                                VIEW_END_REASON to ViewEndReason.VIDEOCHANGE.wire,
                            ),
                        )
                    }
                    emit(
                        IKAnalyticsEventName.VIDEOCHANGE,
                        AnalyticsEventFields(
                            VIDEO_SOURCE_URL to signal.previousVideoSourceUrl,
                            NEW_VIDEO_SOURCE_URL to signal.videoSourceUrl,
                            NEXT_PLAYBACK_ID to newPlaybackId,
                        ),
                    )
                }
                // Set predecessor links for the NEW view:
                //   - videochange  → previousPlaybackId = old pb, previousSessionId null (same session)
                //   - cold start   → both cleared
                previousPlaybackId = if (isLinkedChange) oldPlaybackId else null
                previousSessionId = null
                openView(newPlaybackId)
                playStartMonotonic = now
                emit(IKAnalyticsEventName.VIEWINIT, AnalyticsEventFields(VIDEO_SOURCE_URL to signal.videoSourceUrl, PLAYING_TIME_MS to 0.0))
            }

            is AnalyticsSignal.Play -> {
                if (phase == PlaybackPhase.DISPOSED || phase == PlaybackPhase.ERRORED) return
                if (phase == PlaybackPhase.IDLE) return // must have viewopen first
                // Replay/loop after 'ended'; same view, no duplicate viewstarted.
                playStartMonotonic = if (signal.catchUp) null else now
                emit(IKAnalyticsEventName.PLAY)
                phase = PlaybackPhase.PLAY_REQUESTED
            }

            is AnalyticsSignal.Playing -> {
                closeOpenRebuffer()
                if (!hasEmittedViewStarted) {
                    hasEmittedViewStarted = true
                    val startedAt = playStartMonotonic
                    if (!previousSessionId.isNullOrEmpty() || startedAt == null) {
                        // Not measured: a warm resume (excluded by previous_session_id) or a late attach.
                        emit(IKAnalyticsEventName.VIEWSTARTED, AnalyticsEventFields(VIDEO_STARTUP_TIME_MS to 0.0))
                    } else {
                        emit(IKAnalyticsEventName.VIEWSTARTED, AnalyticsEventFields(VIDEO_STARTUP_TIME_MS to jsRound(now - startedAt)))
                    }
                }
                emit(IKAnalyticsEventName.PLAYING)
                phase = PlaybackPhase.PLAYING
                if (seekOpen) {
                    seekOpen = false
                    val toPositionMs = ctx[PLAYBACK_TIME_INSTANT_MS] as Double? ?: 0.0 // already in ms
                    val seekTimeMs = jsRound(now - seekStartMonotonic)
                    emit(IKAnalyticsEventName.SEEKED, AnalyticsEventFields(TO_POSITION_MS to toPositionMs, SEEK_TIME_MS to seekTimeMs))
                }
            }

            is AnalyticsSignal.Pause -> {
                if (phase == PlaybackPhase.ENDED || phase == PlaybackPhase.DISPOSED) return
                if (phase == PlaybackPhase.SEEKING) return
                if (phase == PlaybackPhase.PAUSED) return
                closeOpenRebuffer()
                emit(IKAnalyticsEventName.PAUSE)
                phase = PlaybackPhase.PAUSED
            }

            is AnalyticsSignal.Timeupdate -> {
                if (phase != PlaybackPhase.PLAYING) return
                // The row's playhead is where the counted time ended, which at a seek is no longer the player's.
                emit(
                    IKAnalyticsEventName.TIMEUPDATE,
                    AnalyticsEventFields(
                        PLAYBACK_TIME_INSTANT_MS to signal.playbackTimeMs,
                        PLAYING_TIME_MS to signal.playingTimeMs,
                        BITRATE to signal.bitrate,
                        PLAYED_DELTA_MS to signal.playedDeltaMs,
                    ),
                )
            }

            is AnalyticsSignal.Seeking -> {
                if (phase == PlaybackPhase.DISPOSED) return
                if (phase == PlaybackPhase.SEEKING) {
                    // A drag sends `seeking` for each position it passes: one seek, timed from where the viewer let go.
                    seekStartMonotonic = now
                    return
                }
                closeOpenRebuffer()
                phaseBeforeSeek = phase
                seekOpen = true
                seekStartMonotonic = now
                emit(IKAnalyticsEventName.SEEKING, AnalyticsEventFields(FROM_POSITION_MS to signal.fromPositionMs))
                phase = PlaybackPhase.SEEKING
            }

            is AnalyticsSignal.Seeked -> {
                if (!seekOpen) return
                seekOpen = false
                val seekTimeMs = jsRound(now - seekStartMonotonic)
                emit(IKAnalyticsEventName.SEEKED, AnalyticsEventFields(TO_POSITION_MS to signal.toPositionMs, SEEK_TIME_MS to seekTimeMs))
                val prior = phaseBeforeSeek
                phaseBeforeSeek = null
                // A `play` during the seek has already moved the phase on. Otherwise playback goes back to
                // what it was doing; a seek away from the end leaves it stopped, not ended.
                if (phase == PlaybackPhase.SEEKING) {
                    phase = when (prior) {
                        PlaybackPhase.PLAYING, PlaybackPhase.BUFFERING -> PlaybackPhase.PLAYING
                        PlaybackPhase.ENDED, null -> PlaybackPhase.PAUSED
                        else -> prior
                    }
                }
            }

            is AnalyticsSignal.Waiting -> {
                // Only mid-play stalls count as rebuffer; initial/resume buffering is video startup.
                if (!hasEmittedViewStarted) return
                if (phase != PlaybackPhase.PLAYING) return
                if (seekOpen) return // do not treat seek as rebuffer
                if (rebufferOpen) return
                rebufferOpen = true
                rebufferReported = false
                rebufferStartMonotonic = now
                phase = PlaybackPhase.BUFFERING
            }

            is AnalyticsSignal.RebufferCheck -> reportRebufferStart()

            is AnalyticsSignal.Renditionchange -> {
                if (phase == PlaybackPhase.IDLE || phase == PlaybackPhase.DISPOSED) return
                // No played_delta_ms: the timeupdate flushed at the switch carries the old rendition's time.
                emit(IKAnalyticsEventName.RENDITIONCHANGE, AnalyticsEventFields(BITRATE to signal.bitrate))
            }

            is AnalyticsSignal.Ended -> {
                if (phase == PlaybackPhase.ENDED || phase == PlaybackPhase.DISPOSED) return
                // 'ended' does not close the view; looping/seeking back replays on the same view.
                emit(IKAnalyticsEventName.ENDED)
                phase = PlaybackPhase.ENDED
            }

            is AnalyticsSignal.Error -> {
                if (phase == PlaybackPhase.DISPOSED || phase == PlaybackPhase.ERRORED) return
                closeOpenRebuffer()
                emit(
                    IKAnalyticsEventName.ERROR,
                    AnalyticsEventFields(
                        ERROR_CODE to signal.errorCode,
                        ERROR_MESSAGE to signal.errorMessage,
                        ERROR_CONTEXT to signal.errorContext,
                    ),
                )
                phase = PlaybackPhase.ERRORED
                if (hasView) {
                    emit(IKAnalyticsEventName.VIEWEND, AnalyticsEventFields(VIEW_END_REASON to ViewEndReason.ERROR.wire))
                    viewEndEmitted = true
                }
            }

            is AnalyticsSignal.ReportError -> {
                // Non-terminal: view stays open. Pre-source (idle) reports are allowed.
                if (phase == PlaybackPhase.DISPOSED) return
                emit(
                    IKAnalyticsEventName.ERROR,
                    AnalyticsEventFields(
                        ERROR_CODE to signal.errorCode,
                        ERROR_MESSAGE to signal.errorMessage,
                        ERROR_CONTEXT to signal.errorContext,
                    ),
                )
            }

            is AnalyticsSignal.Dispose -> {
                if (phase == PlaybackPhase.DISPOSED) return
                if (phase != PlaybackPhase.ERRORED && !viewEndEmitted && hasView) {
                    closeOpenRebuffer()
                    emit(IKAnalyticsEventName.VIEWEND, AnalyticsEventFields(VIEW_END_REASON to ViewEndReason.DISPOSE.wire))
                    viewEndEmitted = true
                }
                phase = PlaybackPhase.DISPOSED
            }

            is AnalyticsSignal.PageHide -> {
                // App teardown. The last reliable point to emit a viewend; the player's
                // dispose may not fire before the host is torn down.
                if (phase == PlaybackPhase.DISPOSED || phase == PlaybackPhase.ERRORED) return
                if (!viewEndEmitted && hasView) {
                    closeOpenRebuffer()
                    emit(IKAnalyticsEventName.VIEWEND, AnalyticsEventFields(VIEW_END_REASON to ViewEndReason.NAVIGATION.wire))
                    viewEndEmitted = true
                }
            }

            is AnalyticsSignal.PageSuspend -> {
                // The host may never come back, so report an open stall now; the view itself stays open.
                if (phase == PlaybackPhase.IDLE || phase == PlaybackPhase.DISPOSED || phase == PlaybackPhase.ERRORED) return
                closeOpenRebuffer()
            }
        }
    }

    private fun openView(playbackId: String) {
        this.playbackId = playbackId
        hasView = true
        phase = PlaybackPhase.VIEW_OPEN
        hasEmittedViewStarted = false
        playStartMonotonic = null
        viewEndEmitted = false
        rebufferOpen = false
        seekOpen = false
        eventOrder = 0
        lastEventName = null
        lastEventMonotonic = 0.0
    }

    fun isPlaying(): Boolean = phase == PlaybackPhase.PLAYING && !viewEndEmitted
}
