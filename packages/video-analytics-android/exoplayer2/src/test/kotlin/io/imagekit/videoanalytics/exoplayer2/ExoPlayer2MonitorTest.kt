package io.imagekit.videoanalytics.exoplayer2

import android.net.Uri
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.robolectric.TestPlayerRunHelper
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.source.ads.AdPlaybackState
import com.google.android.exoplayer2.testutil.ExoPlayerTestRunner
import com.google.android.exoplayer2.testutil.FakeMediaSource
import com.google.android.exoplayer2.testutil.FakeTimeline
import com.google.android.exoplayer2.testutil.TestExoPlayerBuilder
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.upstream.DefaultLoadErrorHandlingPolicy
import com.google.android.exoplayer2.upstream.HttpDataSource
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.AnalyticsHandle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

private const val A = "https://ik.imagekit.io/demo/a.m3u8"
private const val B = "https://ik.imagekit.io/demo/b.mp4"

private val START = listOf("sessioninit", "playerready", "viewinit", "play", "viewstarted", "playing")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoPlayer2MonitorTest {
    private val context = RuntimeEnvironment.getApplication()
    private val server = BeaconServer()
    private val player: ExoPlayer = TestExoPlayerBuilder(context).build()

    @After
    fun tearDown() {
        player.release()
        server.close()
    }

    private fun monitor(): AnalyticsHandle =
        ImageKitVideoAnalytics.monitor(context, player, AnalyticsConfig.Builder("ik_test").ingestUrl(server.ingestUrl).build())

    /** 10 s of fake video and audio. */
    private fun source(url: String, mediaId: String, durationUs: Long = 10_000_000): FakeMediaSource {
        val item = MediaItem.Builder().setUri(Uri.parse(url)).setMediaId(mediaId).build()
        val window = FakeTimeline.TimelineWindowDefinition(
            1, mediaId, true, false, false, false, durationUs, 0, 0, listOf(AdPlaybackState.NONE), item,
        )
        return FakeMediaSource(FakeTimeline(window), ExoPlayerTestRunner.VIDEO_FORMAT, ExoPlayerTestRunner.AUDIO_FORMAT)
    }

    @Test
    fun playToTheEnd() {
        val handle = monitor()
        player.setMediaSource(source(A, "a"))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        val rows = server.rowsUntilDisposed()
        assertEquals(START + listOf("ended", "viewend"), rows.events())
        assertEquals(A, rows.first { it.event == "viewinit" }.videoSourceUrl)
        assertEquals("dispose", rows.last().viewEndReason)
    }

    /** `playUntilPosition` pauses the player once it gets there. */
    @Test
    fun pauseAndResume() {
        val handle = monitor()
        player.setMediaSource(source(A, "a"))
        player.prepare()
        player.play()
        TestPlayerRunHelper.playUntilPosition(player, 0, 3_000)
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        assertEquals(START + listOf("pause", "play", "playing", "ended", "viewend"), server.rowsUntilDisposed().events())
    }

    /** Also settles whether a seek inside the buffer leaves READY: the seek must close either way. */
    @Test
    fun seekWhilePlaying() {
        val states = ArrayList<Int>()
        val handle = monitor()
        player.setMediaSource(source(A, "a"))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_READY)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                states.add(playbackState)
            }
        })
        player.seekTo(6_000)
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        println("states after seekTo inside the buffer: $states")
        assertEquals(START + listOf("seeking", "seeked", "ended", "viewend"), server.rowsUntilDisposed().events())
    }

    @Test
    fun playlistOpensAViewPerItem() {
        val handle = monitor()
        player.setMediaSources(listOf(source(A, "a"), source(B, "b")))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        val rows = server.rowsUntilDisposed()
        assertEquals(
            START + listOf("viewend", "videochange", "viewinit", "play", "viewstarted", "playing", "ended", "viewend"),
            rows.events(),
        )
        assertEquals("videochange", rows.first { it.event == "viewend" }.viewEndReason)
        assertEquals(B, rows.last { it.event == "viewinit" }.videoSourceUrl)
    }

    @Test
    fun prepareAfterAttachKeepsTheSameView() {
        player.setMediaSource(source(A, "a"))
        val handle = monitor()
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        assertEquals(START + listOf("ended", "viewend"), server.rowsUntilDisposed().events())
    }

    @Test
    fun itemsSharingAMediaIdAreSeparateViews() {
        val handle = monitor()
        player.setMediaSources(listOf(source(A, "same"), source(B, "same")))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_ENDED)
        handle.dispose()
        val rows = server.rowsUntilDisposed()
        assertEquals(
            START + listOf("viewend", "videochange", "viewinit", "play", "viewstarted", "playing", "ended", "viewend"),
            rows.events(),
        )
        assertEquals(listOf(A, B), rows.filter { it.event == "viewinit" }.map { it.videoSourceUrl })
    }

    @Test
    fun repeatIsASeekBackOnTheSameView() {
        val handle = monitor()
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.setMediaSource(source(A, "a", durationUs = 2_000_000))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPositionDiscontinuity(player, Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        player.pause()
        TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(player)
        handle.dispose()
        assertEquals(START + listOf("seeking", "seeked", "pause", "viewend"), server.rowsUntilDisposed().events())
    }

    @Test
    fun lateAttachCatchesUp() {
        player.setMediaSource(source(A, "a"))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_READY)
        val handle = monitor()
        handle.dispose()
        assertEquals(START + listOf("viewend"), server.rowsUntilDisposed().events())
    }

    @Test
    fun releaseEndsTheView() {
        monitor()
        player.setMediaSource(source(A, "a"))
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilPlaybackState(player, Player.STATE_READY)
        player.release()
        val rows = server.rowsUntilDisposed()
        assertEquals(START + listOf("viewend"), rows.events())
    }

    @Test
    fun http404EndsTheViewWithTheStatus() {
        val handle = monitor()
        val mediaSource = ProgressiveMediaSource.Factory(DefaultHttpDataSource.Factory())
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
            .createMediaSource(MediaItem.fromUri("${server.baseUrl}/missing.mp4"))
        player.setMediaSource(mediaSource)
        player.prepare()
        player.play()
        TestPlayerRunHelper.runUntilError(player)
        handle.dispose()
        val rows = server.rowsUntilDisposed()
        assertEquals(listOf("sessioninit", "playerready", "viewinit", "play", "error", "viewend"), rows.events())
        val error = rows.first { it.event == "error" }
        assertEquals("ERROR_CODE_IO_BAD_HTTP_STATUS", error.errorCode)
        assertTrue(error.errorContext!!, error.errorContext!!.contains("\"http_status\":404"))
        assertTrue(error.errorContext!!, error.errorContext!!.contains("\"url\":\"${server.baseUrl}/missing.mp4\""))
    }

    @Test
    fun errorDetailsWithoutHttp() {
        val details = errorDetails(PlaybackException("boom", IOException(), PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        assertEquals("ERROR_CODE_IO_UNSPECIFIED", details.codeName)
        assertNull(details.httpStatus)
        val dataSpec = DataSpec(Uri.parse(A))
        val http = HttpDataSource.HttpDataSourceException(
            IOException(), dataSpec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_OPEN,
        )
        val withUrl = errorDetails(PlaybackException("net", http, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(A, withUrl.url)
        assertNull(withUrl.httpStatus)
        assertEquals(C.TIME_UNSET, io.imagekit.videoanalytics.internal.PlayerConstants.TIME_UNSET)
    }
}
