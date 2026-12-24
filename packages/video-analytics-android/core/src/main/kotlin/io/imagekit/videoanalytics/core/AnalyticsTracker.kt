// Orchestrates analytics state machine, encoder, and batch queue.
// Receives signals from the player binding, drives the state machine, and flushes events to ingest.
package io.imagekit.videoanalytics.core

/** All fields optional; omitted fields keep their original value. */
data class MappedAnalyticsError(
    val code: String? = null,
    val message: String? = null,
    val context: String? = null,
)

class AnalyticsTrackerUserConfig(
    val userId: String? = null,
    val customDimensions: Map<String, String>? = null,
    val mapError: ((AnalyticsErrorInfo) -> MappedAnalyticsError?)? = null,
    /** Logs every event and beacon. */
    val debug: Boolean = false,
)

/** The ImageKit SDK embedding the tracker, reported as `imagekit_plugin`. */
data class AnalyticsIntegration(val name: String, val version: String)

class AnalyticsTrackerOptions(
    val config: AnalyticsTrackerUserConfig,
    val imagekitId: String,
    val player: AnalyticsPlayer,
    val platform: AnalyticsPlatform,
    val integration: AnalyticsIntegration,
    /** Monotonic time at which the integration started initializing; defaults to now. */
    val initMonotonicMs: Double? = null,
)

interface AnalyticsTrackerHandle {
    /**
     * Manually report an error into the analytics pipeline without changing
     * player state. Goes through `mapError` like a native player error.
     */
    fun reportError(error: AnalyticsErrorInfo)

    /** Replaces all custom dimensions; events already recorded keep the previous values. */
    fun setCustomDimensions(dims: Map<String, String>)
    fun getCustomDimensions(): Map<String, String>

    /** Flushes pending events and stops listening to the player and host. */
    fun dispose()
}

/** `^cd_\d+$` (ASCII digits, as JS `\d`). */
private fun isCustomDimensionSlot(slot: String): Boolean {
    if (!slot.startsWith("cd_")) return false
    val digits = slot.substring(3)
    return digits.isNotEmpty() && digits.all { it in '0'..'9' }
}

/** Slots keep the map's iteration order, as a JS object keeps insertion order. */
private fun sanitizeCustomDimensions(dims: Map<String, String>?, warn: (String) -> Unit): Map<String, String>? {
    if (dims == null) return null
    val out = LinkedHashMap<String, String>()
    for ((slot, value) in dims) {
        if (!isCustomDimensionSlot(slot)) {
            warn("custom dimension \"$slot\" dropped: key must look like cd_1")
            continue
        }
        if (value.isEmpty()) {
            warn("custom dimension \"$slot\" dropped: value is empty")
            continue
        }
        out[slot] = value
    }
    return out.ifEmpty { null }
}

private fun secondsToMs(seconds: Double?): Double? {
    if (seconds == null || seconds.isNaN() || seconds.isInfinite()) return null
    return jsRound(seconds * 1000)
}

/** Never throws: if the tracker cannot start, analytics is disabled and the player is unaffected. */
fun createAnalyticsTracker(options: AnalyticsTrackerOptions): AnalyticsTrackerHandle =
    try {
        AnalyticsTracker(options)
    } catch (e: Exception) {
        options.platform.log(AnalyticsLogLevel.WARN, "analytics disabled: tracker failed to start", e)
        DisabledAnalyticsTracker
    }

private object DisabledAnalyticsTracker : AnalyticsTrackerHandle {
    override fun reportError(error: AnalyticsErrorInfo) {}
    override fun setCustomDimensions(dims: Map<String, String>) {}
    override fun getCustomDimensions(): Map<String, String> = emptyMap()
    override fun dispose() {}
}

private class PendingRotation(
    val sessionId: String,
    val sessionStartDate: String,
    val sessionStartTimeIso: String,
)

private enum class ErrorKind { NATIVE, REPORT }

private class AnalyticsTracker(options: AnalyticsTrackerOptions) : AnalyticsTrackerHandle {
    private val userConfig = options.config
    private val player = options.player
    private val platform = options.platform
    private val clock = platform.clock
    private val initMonotonicMs = options.initMonotonicMs ?: clock.monotonicNow()
    private val sessionStore = sessionStoreFor(platform.storage)

    // Holds the new session identity during a rotation. Applied only once the state machine has
    // emitted the OLD view's closing viewend (via the onSessionInit callback), so that viewend
    // keeps the old session_id.
    private var pendingRotation: PendingRotation? = null

    // Set while a page-hide, hidden or dispose step queues its closing rows: a flush made before the
    // step's own must also outlive the page.
    private var closingFlushReason: FlushReason? = null

    // The open view's URL, from its load_start. Every row of the view carries it.
    private var viewSourceUrl: String? = null
    private val playedTime = PlayedTimeCounter(ANALYTICS_MAX_TIMEUPDATE_GAP_MS)
    private var stopTicks: (() -> Unit)? = null
    private var lastReportMonotonic: Double
    private var resumeCountingAfterSeek = false
    private val context: IKAnalyticsClientContext
    private val batchQueue: BatchQueue
    private val stateMachine: AnalyticsStateMachine

    // The bitrate last read; at a rendition switch it is still the old rendition's.
    private var windowBitrate: Double? = null
    private var unsubscribeLifecycle: (() -> Unit)? = null
    private var unsubscribe: (() -> Unit)? = null

    init {
        // First touch on a fresh host start is never a rotation; it seeds the tracker context.
        val session = sessionStore.resolve(clock.now()).identity
        val playerInstanceId = createPlayerInstanceId()
        lastReportMonotonic = clock.monotonicNow()

        val device = platform.getDeviceContext()
        context = IKAnalyticsClientContext(
            imagekitId = options.imagekitId,
            sessionId = session.sessionId,
            playerInstanceId = playerInstanceId,
            userId = userConfig.userId,
            pageUrl = device.pageUrl,
            deviceDisplayWidth = device.deviceDisplayWidth,
            deviceDisplayHeight = device.deviceDisplayHeight,
            deviceDisplayDpr = device.deviceDisplayDpr,
            userAgent = device.userAgent,
            sessionStartDate = session.sessionStartDate,
            sessionStartTimeIso = isoString(session.sessionStartTimeMs),
            playerSoftware = player.software,
            playerSoftwareVersion = player.softwareVersion,
            imagekitPlugin = options.integration.name,
            imagekitPluginVersion = options.integration.version,
            customDimensions = sanitizeCustomDimensions(userConfig.customDimensions) {
                platform.log(AnalyticsLogLevel.WARN, it, null)
            },
            webdriver = if (device.webdriver == true) true else null,
        )

        val debugEnabled = userConfig.debug
        batchQueue = BatchQueue(
            BatchQueueOptions(
                ingestUrl = ANALYTICS_INGEST_URL,
                flushIntervalMs = ANALYTICS_FLUSH_INTERVAL_MS,
                maxBatchSize = ANALYTICS_MAX_BATCH_SIZE,
                transport = platform.transport,
                debugLog = { message, data -> if (debugEnabled) platform.log(AnalyticsLogLevel.DEBUG, message, data) },
                clock = clock,
            ),
        )

        stateMachine = AnalyticsStateMachine(
            AnalyticsStateMachineCallbacks(
                onSessionInit = {
                    // On a rotation, flip to the new session here — after the old view's
                    // viewend(sessionrotate) has been emitted, before sessioninit.
                    pendingRotation?.let { rotation ->
                        // Context travels per batch: ship the old view's queued viewend under the old session.
                        batchQueue.flush(FlushReason.MANUAL)
                        context.sessionId = rotation.sessionId
                        context.sessionStartDate = rotation.sessionStartDate
                        context.sessionStartTimeIso = rotation.sessionStartTimeIso
                        pendingRotation = null
                    }
                },
                onEvent = ::pushEvent,
            ),
            AnalyticsStateMachineIds(eventId = ::createEventId, playbackId = ::createPlaybackId),
            clock::monotonicNow,
        )

        stateMachine.dispatch(AnalyticsSignal.SessionInit)

        unsubscribeLifecycle = platform.lifecycle.subscribe(
            LifecycleHandlers(
                // A hidden app may be terminated without another signal.
                onHidden = onLifecycle(FlushReason.VISIBILITY_HIDDEN) { flushCounted() },
                onUnload = onLifecycle(FlushReason.PAGEHIDE) {
                    flushCounted()
                    stateMachine.dispatch(AnalyticsSignal.PageHide, ::captureContext)
                },
                onSuspend = onLifecycle(FlushReason.PAGEHIDE) {
                    flushCounted()
                    stateMachine.dispatch(AnalyticsSignal.PageSuspend, ::captureContext)
                },
            ),
        )

        unsubscribe = player.subscribe { sig ->
            try {
                onSignal(sig)
            } catch (e: Exception) {
                internalError(e)
            }
        }
    }

    private fun warn(message: String, data: Any? = null) {
        platform.log(AnalyticsLogLevel.WARN, message, data)
    }

    private fun debug(message: String, data: Any? = null) {
        if (userConfig.debug) platform.log(AnalyticsLogLevel.DEBUG, message, data)
    }

    private fun internalError(err: Exception) {
        warn("internal error; some analytics may be missing", err)
    }

    private fun capturePlayerUiContext() {
        val ui = player.getUiContext()
        val w = jsRound(ui.width ?: 0.0)
        val h = jsRound(ui.height ?: 0.0)
        val width = if (w > 0) w else context.playerWidthPixels
        val height = if (h > 0) h else context.playerHeightPixels
        if (width != context.playerWidthPixels || height != context.playerHeightPixels) {
            // Context travels per batch: rows queued under the old size ship with it; rows queued before
            // any size was known take the first one.
            if (context.playerWidthPixels != null || context.playerHeightPixels != null) {
                batchQueue.flush(closingFlushReason ?: FlushReason.MANUAL)
            }
            context.playerWidthPixels = width
            context.playerHeightPixels = height
        }
        ui.autoplay?.let { context.playerAutoplay = it }
        ui.preload?.let { context.playerPreload = it }
    }

    private fun pushEvent(event: AnalyticsEvent) {
        debug("event ${event.event.wire}", event)
        capturePlayerUiContext()
        batchQueue.push(encodeEventRowV1(event, clock.now()), context)
    }

    private fun captureContext(): AnalyticsEventFields {
        val snapshot = player.getSnapshot()
        return AnalyticsEventFields(
            EventField.VIDEO_SOURCE_URL to viewSourceUrl,
            EventField.VIDEO_WIDTH_PIXELS to jsTruthyNumber(snapshot.videoWidth),
            EventField.VIDEO_HEIGHT_PIXELS to jsTruthyNumber(snapshot.videoHeight),
            EventField.VIDEO_TOTAL_DURATION_MS to secondsToMs(snapshot.duration),
            EventField.PLAYBACK_TIME_INSTANT_MS to secondsToMs(player.getCurrentTime()),
            EventField.PLAYING_TIME_MS to playedTime.total,
            EventField.VIDEO_UPSCALE_PERCENTAGE to snapshot.upscalePercentage,
            EventField.VIDEO_DOWNSCALE_PERCENTAGE to snapshot.downscalePercentage,
            EventField.AUDIO_CODEC to snapshot.audioCodec,
            EventField.VIDEO_CODEC to snapshot.videoCodec,
        )
    }

    /**
     * Rotates the session when the persisted one has expired: closes the current view
     * (`viewend(sessionrotate)`) and opens a warm-resume view. Called only on user-intent
     * signals (load_start / play / seeking) so background events like `pause` or
     * `timeupdate` never rotate. Touches `last_activity` (throttled) on every call.
     */
    private fun checkSessionRotation() {
        val previousSessionId = context.sessionId
        val resolution = sessionStore.resolve(clock.now())
        if (!resolution.rotated) return
        val identity = resolution.identity
        // Defer applying the new identity until onSessionInit: mutating context here would
        // stamp the OLD view's closing viewend with the new session_id.
        pendingRotation = PendingRotation(
            sessionId = identity.sessionId,
            sessionStartDate = identity.sessionStartDate,
            sessionStartTimeIso = isoString(identity.sessionStartTimeMs),
        )
        stateMachine.dispatch(AnalyticsSignal.SessionRotated(previousSessionId, viewSourceUrl), ::captureContext)
        playedTime.resetTotal()
    }

    /**
     * Runs the user's `mapError`, then dispatches. `NATIVE` errors end the view;
     * `REPORT` errors (from `reportError`) leave it open.
     */
    private fun dispatchError(error: AnalyticsErrorInfo, kind: ErrorKind) {
        var code = error.code
        var message = error.message
        var errCtx = error.context
        userConfig.mapError?.let { mapError ->
            try {
                mapError(AnalyticsErrorInfo(code, message, errCtx))?.let { mapped ->
                    mapped.code?.let { code = it }
                    mapped.message?.let { message = it }
                    mapped.context?.let { errCtx = it }
                }
            } catch (e: Exception) {
                warn("mapError threw; reporting the unmapped error", e)
            }
        }
        val errorCode = code.ifEmpty { "UNKNOWN" }
        stateMachine.dispatch(
            if (kind == ErrorKind.REPORT) {
                AnalyticsSignal.ReportError(errorCode, message, errCtx)
            } else {
                AnalyticsSignal.Error(errorCode, message, errCtx)
            },
            ::captureContext,
        )
    }

    private fun currentTimeMsOrZero(): Double = secondsToMs(player.getCurrentTime()) ?: 0.0

    private fun readBitrate(): Double? {
        windowBitrate = player.getBitrate()
        return windowBitrate
    }

    private fun readRate(): Double {
        val rate = player.getPlaybackRate()
        return if (rate != null && rate > 0) rate else 1.0
    }

    /**
     * Sends the time counted since the last row as a `timeupdate`, weighted with `bitrate`.
     * A null `bitrate` reads the current one, as the TS default parameter does for `undefined`.
     */
    private fun report(bitrateArg: Double? = null) {
        val bitrate = bitrateArg ?: readBitrate()
        // The state machine drops timeupdate outside `playing`; the time stays for the next row.
        if (!stateMachine.isPlaying()) return
        lastReportMonotonic = clock.monotonicNow()
        stateMachine.dispatch(
            AnalyticsSignal.Timeupdate(
                playbackTimeMs = playedTime.position,
                playingTimeMs = playedTime.total,
                playedDeltaMs = playedTime.takeUnreported(),
                bitrate = bitrate,
            ),
            ::captureContext,
        )
    }

    private fun tick() {
        playedTime.tick(currentTimeMsOrZero(), clock.monotonicNow(), readRate())
    }

    private fun onTick() {
        if (!playedTime.isCounting) return
        tick()
        val due = clock.monotonicNow() - lastReportMonotonic >= ANALYTICS_TIMEUPDATE_THROTTLE_MS
        if (due && playedTime.hasUnreported) report()
    }

    private fun startCounting() {
        if (!stateMachine.isPlaying()) return
        playedTime.start(currentTimeMsOrZero(), clock.monotonicNow(), readRate())
        if (stopTicks == null) {
            stopTicks = scheduleRepeating(
                clock,
                {
                    try {
                        onTick()
                    } catch (e: Exception) {
                        internalError(e)
                    }
                },
                ANALYTICS_PLAYHEAD_TICK_MS,
            )
        }
    }

    private fun stopTimer() {
        stopTicks?.invoke()
        stopTicks = null
    }

    /** Counts up to where playback stopped and sends it before the stop is dispatched. */
    private fun stopCounting() {
        stopTimer()
        playedTime.stop(currentTimeMsOrZero(), clock.monotonicNow(), readRate())
        if (playedTime.hasUnreported) report()
    }

    /**
     * Same, at a seek or source change, where the player already reports the new position.
     * Returns the position left.
     */
    private fun stopCountingAtJump(knownFromMs: Double? = null): Double {
        stopTimer()
        val fromMs = playedTime.seek(clock.monotonicNow(), knownFromMs)
        if (playedTime.hasUnreported) report()
        return fromMs
    }

    /** Sends what played up to now without stopping counting. */
    private fun flushCounted(bitrateArg: Double? = null) {
        val bitrate = bitrateArg ?: readBitrate()
        tick()
        if (playedTime.hasUnreported) report(bitrate)
    }

    private fun onSignal(sig: PlayerSignal) {
        when (sig) {
            is PlayerSignal.PlayerReady -> {
                val playerStartupMs = jsRound(clock.monotonicNow() - initMonotonicMs)
                val pageLoadMs = platform.getPageLoadTimeMs(initMonotonicMs)
                stateMachine.dispatch(AnalyticsSignal.PlayerReady(playerStartupMs, pageLoadMs))
            }

            is PlayerSignal.LoadStart -> {
                stopCountingAtJump()
                checkSessionRotation()
                val videoSourceUrl = sig.sourceUrl
                val prevSourceUrl = viewSourceUrl

                viewSourceUrl = videoSourceUrl
                player.resetSourceState()

                stateMachine.dispatch(
                    AnalyticsSignal.LoadStart(videoSourceUrl, prevSourceUrl),
                    ::captureContext,
                )
                // Reset only now: the old view's closing viewend above still reports its playing time.
                playedTime.resetTotal()
                playedTime.position = 0.0
                resumeCountingAfterSeek = false
                lastReportMonotonic = clock.monotonicNow()
            }

            is PlayerSignal.Play -> {
                checkSessionRotation()
                stateMachine.dispatch(AnalyticsSignal.Play(sig.catchUp), ::captureContext)
            }

            is PlayerSignal.Playing -> {
                stateMachine.dispatch(AnalyticsSignal.Playing, ::captureContext)
                startCounting()
                readBitrate()
            }

            is PlayerSignal.RenditionChange -> {
                // Close the window at the switch so the time on the old rendition is weighted with its bitrate.
                flushCounted(windowBitrate)
                stateMachine.dispatch(AnalyticsSignal.Renditionchange(readBitrate()), ::captureContext)
            }

            is PlayerSignal.Pause -> {
                stopCounting()
                stateMachine.dispatch(AnalyticsSignal.Pause, ::captureContext)
            }

            is PlayerSignal.Timeupdate -> onTick()

            is PlayerSignal.Seeking -> {
                // A drag sends several `seeking`s; only the first sees whether playback was running.
                if (playedTime.isCounting) resumeCountingAfterSeek = true
                val fromMs = stopCountingAtJump(secondsToMs(sig.fromTime))
                checkSessionRotation()
                stateMachine.dispatch(AnalyticsSignal.Seeking(fromMs), ::captureContext)
            }

            is PlayerSignal.Seeked -> {
                val toMs = currentTimeMsOrZero()
                playedTime.position = toMs
                stateMachine.dispatch(AnalyticsSignal.Seeked(toMs), ::captureContext)
                if (resumeCountingAfterSeek) startCounting()
                resumeCountingAfterSeek = false
            }

            is PlayerSignal.Waiting -> {
                stopCounting()
                stateMachine.dispatch(AnalyticsSignal.Waiting, ::captureContext)
                // Report the stall once it has lasted the minimum; a shorter one is dropped when it closes.
                clock.schedule({
                    try {
                        stateMachine.dispatch(AnalyticsSignal.RebufferCheck, ::captureContext)
                    } catch (e: Exception) {
                        internalError(e)
                    }
                }, ANALYTICS_MIN_REBUFFER_MS)
            }

            is PlayerSignal.Ended -> {
                stopCounting()
                stateMachine.dispatch(AnalyticsSignal.Ended, ::captureContext)
            }

            is PlayerSignal.Error -> {
                stopCounting()
                dispatchError(sig.error, ErrorKind.NATIVE)
            }

            is PlayerSignal.Dispose -> {
                closingFlushReason = FlushReason.DISPOSE
                try {
                    stopCounting()
                    stateMachine.dispatch(AnalyticsSignal.Dispose, ::captureContext)
                } finally {
                    closingFlushReason = null
                }
                batchQueue.dispose()
                unsubscribeLifecycle?.invoke()
            }
        }
    }

    // Count the time played so far, emit the closing event if any, then ship: the rows these steps
    // add go out in the same flush. Each step is isolated so a failure still ships what is queued.
    private fun onLifecycle(reason: FlushReason, beforeFlush: () -> Unit): () -> Unit = {
        closingFlushReason = reason
        try {
            beforeFlush()
        } catch (e: Exception) {
            internalError(e)
        } finally {
            closingFlushReason = null
        }
        batchQueue.flush(reason)
    }

    override fun reportError(error: AnalyticsErrorInfo) {
        try {
            dispatchError(error.copy(), ErrorKind.REPORT)
        } catch (e: Exception) {
            internalError(e)
        }
    }

    override fun setCustomDimensions(dims: Map<String, String>) {
        // Context travels per batch, so ship queued events before their dimensions change.
        batchQueue.flush(FlushReason.MANUAL)
        context.customDimensions = sanitizeCustomDimensions(dims) { warn(it) }
    }

    override fun getCustomDimensions(): Map<String, String> = context.customDimensions ?: emptyMap()

    override fun dispose() {
        try {
            // Same as the player's dispose signal: apps often tear the tracker down without one.
            onSignal(PlayerSignal.Dispose)
        } catch (e: Exception) {
            internalError(e)
        }
        unsubscribe?.invoke()
    }
}
