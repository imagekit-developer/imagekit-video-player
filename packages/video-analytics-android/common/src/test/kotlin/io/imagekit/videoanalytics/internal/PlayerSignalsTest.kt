package io.imagekit.videoanalytics.internal

import io.imagekit.videoanalytics.core.PlayerSignal
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_AUTO_TRANSITION
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_SEEK
import io.imagekit.videoanalytics.internal.PlayerConstants.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_BUFFERING
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_ENDED
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_IDLE
import io.imagekit.videoanalytics.internal.PlayerConstants.STATE_READY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val URL = "https://ik.imagekit.io/demo/a.m3u8"
private const val TRANSITION_AUTO = 1
private const val TRANSITION_SEEK = 2
private const val TRANSITION_PLAYLIST_CHANGED = 3
private const val TRANSITION_REPEAT = 0

class PlayerSignalsTest {
    private val bridge = FakeBridge()
    private val clock = ManualClock()
    private var viewSize: Size2D? = null
    private val signals = PlayerSignals(bridge, clock, density = 2.0) { viewSize }
    private val sent = ArrayList<PlayerSignal>()

    init {
        signals.subscribe { sent.add(it) }
    }

    /** Signal names, drained. */
    private fun taken(): List<String> {
        val out = sent.map { name(it) }
        sent.clear()
        return out
    }

    private fun name(s: PlayerSignal): String = when (s) {
        is PlayerSignal.LoadStart -> "load_start(${s.sourceUrl})"
        is PlayerSignal.Seeking -> "seeking(${s.fromTime})"
        is PlayerSignal.Error -> "error(${s.error.code})"
        is PlayerSignal.Play -> if (s.catchUp) "play(catch_up)" else "play"
        else -> s::class.java.simpleName.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()
    }

    private fun startPlaying() {
        bridge.media = MediaInfo(URL)
        signals.start()
        bridge.setState(playWhenReady = true, state = STATE_BUFFERING)
        bridge.setState(state = STATE_READY)
        taken()
    }

    @Test
    fun coldStart() {
        bridge.playWhenReady = true
        signals.start()
        assertEquals(emptyList<String>(), taken())
        bridge.media = MediaInfo(URL)
        bridge.events!!.onMediaItemTransition(bridge.media, TRANSITION_PLAYLIST_CHANGED)
        assertEquals(listOf("load_start($URL)"), taken())
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("play"), taken())
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("playing"), taken())
    }

    @Test
    fun lateAttachWhilePlaying() {
        bridge.media = MediaInfo(URL)
        bridge.setState(playWhenReady = true, state = STATE_READY)
        signals.start()
        assertEquals(listOf("load_start($URL)", "play(catch_up)", "playing"), taken())
    }

    @Test
    fun lateAttachDuringStartup() {
        bridge.media = MediaInfo(URL)
        bridge.setState(playWhenReady = true, state = STATE_BUFFERING)
        signals.start()
        assertEquals(listOf("load_start($URL)", "play(catch_up)"), taken())
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("playing"), taken())
    }

    @Test
    fun attachedWhilePausedThenPlayIsMeasured() {
        bridge.media = MediaInfo(URL)
        bridge.setState(playWhenReady = false, state = STATE_READY)
        signals.start()
        assertEquals(listOf("load_start($URL)"), taken())
        bridge.setState(playWhenReady = true)
        assertEquals(listOf("play", "playing"), taken())
    }

    @Test
    fun pauseAndResume() {
        startPlaying()
        bridge.setState(playWhenReady = false)
        assertEquals(listOf("pause"), taken())
        bridge.setState(playWhenReady = true)
        assertEquals(listOf("play", "playing"), taken())
    }

    @Test
    fun stallIsWaitingButStartupBufferingIsNot() {
        bridge.media = MediaInfo(URL)
        signals.start()
        bridge.setState(playWhenReady = true, state = STATE_BUFFERING)
        assertEquals(listOf("load_start($URL)", "play"), taken())
        bridge.setState(state = STATE_READY)
        bridge.setState(state = STATE_BUFFERING)
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("playing", "waiting", "playing"), taken())
    }

    @Test
    fun startAdjustmentOnTheNextItemIsNotASeek() {
        startPlaying()
        val next = "https://ik.imagekit.io/demo/b.mp4"
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 3000, 0, 1)
        bridge.itemIndex = 1
        bridge.media = MediaInfo(next)
        bridge.positionMs = 0
        bridge.state = STATE_BUFFERING
        bridge.events!!.onMediaItemTransition(bridge.media, TRANSITION_SEEK)
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK_ADJUSTMENT, 0, 1, 1)
        clock.advance()
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("load_start($next)", "play", "playing"), taken())
    }

    @Test
    fun seekWhilePlaying() {
        startPlaying()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 5000, 0, 0)
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("seeking(5.0)"), taken())
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK_ADJUSTMENT, 8000, 0, 0)
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("seeked"), taken())
    }

    @Test
    fun seekInsideTheBufferThatNeverLeavesReady() {
        startPlaying()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 5000, 0, 0)
        assertEquals(listOf("seeking(5.0)"), taken())
        clock.advance()
        assertEquals(listOf("seeked"), taken())
    }

    @Test
    fun stopDuringASeekEndsItAndPauses() {
        startPlaying()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 5000, 0, 0)
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("seeking(5.0)"), taken())
        bridge.setState(state = STATE_IDLE)
        assertEquals(listOf("seeked", "pause"), taken())
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("play"), taken())
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("playing"), taken())
    }

    @Test
    fun stopDuringAPausedSeekEndsIt() {
        bridge.media = MediaInfo(URL)
        bridge.state = STATE_READY
        signals.start()
        taken()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 1000, 0, 0)
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("seeking(1.0)"), taken())
        bridge.setState(state = STATE_IDLE)
        assertEquals(listOf("seeked"), taken())
    }

    @Test
    fun playDuringASeekIsSentAfterIt() {
        bridge.media = MediaInfo(URL)
        bridge.state = STATE_READY
        signals.start()
        taken()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 1000, 0, 0)
        bridge.setState(state = STATE_BUFFERING)
        bridge.setState(playWhenReady = true)
        assertEquals(listOf("seeking(1.0)"), taken())
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("seeked", "play", "playing"), taken())
    }

    @Test
    fun endedThenReplay() {
        startPlaying()
        bridge.setState(state = STATE_ENDED)
        assertEquals(listOf("ended"), taken())
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_SEEK, 60000, 0, 0)
        bridge.setState(state = STATE_BUFFERING)
        bridge.setState(state = STATE_READY)
        assertEquals(listOf("seeking(60.0)", "seeked", "play", "playing"), taken())
    }

    @Test
    fun repeatIsASeekToTheStart() {
        startPlaying()
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_AUTO_TRANSITION, 12000, 0, 0)
        bridge.events!!.onMediaItemTransition(bridge.media, TRANSITION_REPEAT)
        assertEquals(listOf("seeking(12.0)", "seeked"), taken())
    }

    @Test
    fun playlistMovesOnToTheNextItem() {
        startPlaying()
        bridge.itemIndex = 1
        bridge.media = MediaInfo("https://ik.imagekit.io/demo/b.mp4")
        bridge.events!!.onPositionDiscontinuity(DISCONTINUITY_REASON_AUTO_TRANSITION, 12000, 0, 1)
        bridge.events!!.onMediaItemTransition(bridge.media, TRANSITION_AUTO)
        assertEquals(listOf("load_start(https://ik.imagekit.io/demo/b.mp4)", "play", "playing"), taken())
    }

    @Test
    fun replacingTheItemOpensANewView() {
        bridge.media = MediaInfo(URL)
        bridge.setState(playWhenReady = true, state = STATE_READY)
        signals.start()
        taken()
        bridge.events!!.onMediaItemTransition(MediaInfo("$URL?token=2"), TRANSITION_PLAYLIST_CHANGED)
        assertEquals(listOf("load_start($URL?token=2)", "play", "playing"), taken())
    }

    @Test
    fun audioFocusLossIsAPauseButScrubbingIsNot() {
        startPlaying()
        bridge.setState(suppression = PlayerConstants.SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertEquals(listOf("pause"), taken())
        bridge.setState(suppression = 0)
        assertEquals(listOf("play", "playing"), taken())
        bridge.setState(suppression = 4)
        assertEquals(emptyList<String>(), taken())
    }

    @Test
    fun stopIsAPause() {
        startPlaying()
        bridge.setState(state = STATE_IDLE)
        assertEquals(listOf("pause"), taken())
    }

    @Test
    fun errorEndsTheViewAndPrepareRetriesInANewOne() {
        startPlaying()
        bridge.positionMs = 1234
        bridge.events!!.onPlayerError(PlayerErrorDetails("ERROR_CODE_IO_BAD_HTTP_STATUS", "Response code: 404", 404, URL))
        bridge.setState(state = STATE_IDLE)
        assertEquals(listOf("error(ERROR_CODE_IO_BAD_HTTP_STATUS)"), taken())
        bridge.setState(state = STATE_BUFFERING)
        assertEquals(listOf("load_start($URL)", "play"), taken())
    }

    @Test
    fun errorContextJson() {
        val info = playerErrorInfo(PlayerErrorDetails("ERROR_CODE_IO_BAD_HTTP_STATUS", "Response code: 404", 404, URL), 1234)
        assertEquals("""{"http_status":404,"playhead_ms":1234,"url":"$URL"}""", info.context)
        assertEquals("UNKNOWN", playerErrorInfo(PlayerErrorDetails("", null, null, null), null).code)
        assertEquals("{}", playerErrorInfo(PlayerErrorDetails("X", null, null, null), -1).context)
    }

    private fun format(width: Int, height: Int, bitrate: Int, average: Int = -1, peak: Int = -1, codecs: String? = null) =
        FormatInfo(width, height, bitrate, average, peak, codecs)

    @Test
    fun renditionChangeOnlyForTheItemOnScreen() {
        startPlaying()
        val events = bridge.events!!
        events.onVideoInputFormatChanged(format(640, 360, 800_000, codecs = "avc1.64001e"), 0)
        assertEquals(emptyList<String>(), taken())
        events.onVideoInputFormatChanged(format(1280, 720, 2_500_000, codecs = "avc1.64001f"), 0)
        assertEquals(listOf("rendition_change"), taken())
        events.onVideoInputFormatChanged(format(640, 360, 800_000), 1)
        assertEquals(emptyList<String>(), taken())
        assertEquals(2_500_000.0, signals.getBitrate()!!, 0.0)
        assertEquals("avc1.64001f", signals.getSnapshot().videoCodec)
    }

    @Test
    fun bitrateFallsBackToAverageThenPeak() {
        startPlaying()
        bridge.events!!.onVideoInputFormatChanged(format(640, 360, -1, average = 700_000, peak = 900_000), 0)
        assertEquals(700_000.0, signals.getBitrate()!!, 0.0)
        bridge.events!!.onVideoInputFormatChanged(format(640, 360, -1, peak = 900_000), 0)
        assertEquals(900_000.0, signals.getBitrate()!!, 0.0)
        bridge.events!!.onVideoInputFormatChanged(format(640, 360, -1), 0)
        assertNull(signals.getBitrate())
    }

    @Test
    fun replacingTheItemDropsItsFormats() {
        startPlaying()
        bridge.events!!.onVideoInputFormatChanged(format(640, 360, 800_000, codecs = "avc1.64001e"), 0)
        bridge.media = MediaInfo("https://ik.imagekit.io/demo/b.mp4")
        bridge.events!!.onMediaItemTransition(bridge.media, TRANSITION_PLAYLIST_CHANGED)
        assertNull(signals.getBitrate())
        assertNull(signals.getSnapshot().videoCodec)
    }

    @Test
    fun snapshotSizesAndScale() {
        startPlaying()
        bridge.durationMs = 12_500
        bridge.videoSize = VideoSizeInfo(1920, 1080, 0, 1f)
        bridge.events!!.onSurfaceSizeChanged(1920, 1080)
        val snapshot = signals.getSnapshot()
        assertEquals(1920.0, snapshot.videoWidth!!, 0.0)
        assertEquals(12.5, snapshot.duration!!, 0.0)
        // 1080 px surface at density 2 is 960 dp: the 1920-wide video is shown at half size.
        assertEquals(50.0, snapshot.downscalePercentage!!, 0.0)
        assertEquals(960.0, signals.getUiContext().width!!, 0.0)

        viewSize = Size2D(400.0, 300.0)
        assertEquals(400.0, signals.getUiContext().width!!, 0.0)
        signals.setPlayerSize(320.0, 180.0)
        assertEquals(320.0, signals.getUiContext().width!!, 0.0)

        bridge.videoSize = VideoSizeInfo(1080, 1920, 90, 1f)
        assertEquals(1920.0, signals.getSnapshot().videoWidth!!, 0.0)
        bridge.videoSize = VideoSizeInfo(720, 576, 0, 16f / 15f)
        assertEquals(768.0, signals.getSnapshot().videoWidth!!, 0.0)
    }

    @Test
    fun detachedSurfaceKeepsTheLastSize() {
        startPlaying()
        bridge.videoSize = VideoSizeInfo(1920, 1080, 0, 1f)
        bridge.events!!.onSurfaceSizeChanged(1920, 1080)
        bridge.events!!.onSurfaceSizeChanged(0, 0)
        assertEquals(50.0, signals.getSnapshot().downscalePercentage!!, 0.0)
        assertEquals(960.0, signals.getUiContext().width!!, 0.0)
        bridge.events!!.onSurfaceSizeChanged(960, 540)
        assertEquals(75.0, signals.getSnapshot().downscalePercentage!!, 0.0)
    }

    @Test
    fun releaseCallsBackAndUnsubscribeStopsListening() {
        var released = false
        signals.onReleased = { released = true }
        startPlaying()
        bridge.events!!.onPlayerReleased()
        assertEquals(true, released)
        val unsubscribe = signals.subscribe { sent.add(it) }
        unsubscribe()
        assertEquals(1, bridge.removeCount)
        assertNull(bridge.events)
    }
}
