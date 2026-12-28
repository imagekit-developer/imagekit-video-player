package io.imagekit.videoanalytics.internal

import android.app.Activity
import android.content.res.Configuration
import android.os.Looper
import com.sun.net.httpserver.HttpServer
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.common.BuildConfig
import io.imagekit.videoanalytics.core.LifecycleHandlers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerMonitorsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val beacons = LinkedBlockingQueue<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/b") { exchange ->
            val query = exchange.requestURI.rawQuery
            val d = query.split("&").first { it.startsWith("d=") }.removePrefix("d=")
            val gzipped = Base64.getUrlDecoder().decode(d)
            beacons.add(GZIPInputStream(ByteArrayInputStream(gzipped)).readBytes().toString(Charsets.UTF_8))
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        start()
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private fun config() = AnalyticsConfig.Builder("ik_test")
        .ingestUrl("http://127.0.0.1:${server.address.port}/b")
        .build()

    private fun mainBridge() = FakeBridge { Looper.getMainLooper() }

    /** Waits for the next beacon; completions are posted back to the main looper. */
    private fun nextBeacon(): String {
        val beacon = beacons.poll(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        return assertNotNull("no beacon sent", beacon).let { beacon!! }
    }

    @Test
    fun disposeShipsTheViewWithTheAndroidContext() {
        val bridge = mainBridge()
        bridge.media = MediaInfo("https://ik.imagekit.io/demo/a.m3u8")
        bridge.playWhenReady = true
        bridge.state = PlayerConstants.STATE_READY
        val handle = PlayerMonitors.monitor(context, Any(), bridge, config(), null)
        assertNotNull(bridge.events)
        handle.dispose()
        val beacon = nextBeacon()
        for (event in listOf("sessioninit", "playerready", "viewinit", "play", "viewstarted", "playing", "viewend")) {
            assertTrue("$event missing from $beacon", beacon.contains("\"$event\""))
        }
        assertTrue(beacon, beacon.contains("\"r\":\"dispose\""))
        assertTrue(beacon, beacon.contains("\"ik\":\"ik_test\""))
        assertTrue(beacon, beacon.contains("\"ip\":\"imagekit-video-analytics-android\",\"ipv\":\"${BuildConfig.SDK_VERSION}\""))
        assertTrue(beacon, beacon.contains("\"psw\":\"ExoPlayer\",\"psv\":\"2.17.0\""))
        assertEquals(1, bridge.removeCount)
    }

    @Test
    fun playerSizeKnownOnlyAfterMonitorIsSent() {
        val bridge = mainBridge()
        bridge.media = MediaInfo("https://ik.imagekit.io/demo/a.m3u8")
        val handle = PlayerMonitors.monitor(context, Any(), bridge, config(), null)
        val density = context.resources.displayMetrics.density
        bridge.events!!.onSurfaceSizeChanged((640 * density).toInt(), (360 * density).toInt())
        bridge.playWhenReady = true
        bridge.state = PlayerConstants.STATE_READY
        bridge.events!!.onPlaybackStateChanged()
        handle.dispose()
        val beacon = nextBeacon()
        assertTrue(beacon, beacon.contains("\"playing\""))
        assertTrue(beacon, beacon.contains("\"pw\":640"))
        assertTrue(beacon, beacon.contains("\"ph\":360"))
    }

    @Test
    fun releaseEndsTheView() {
        val bridge = mainBridge()
        bridge.media = MediaInfo("https://ik.imagekit.io/demo/a.mp4")
        PlayerMonitors.monitor(context, Any(), bridge, config(), null)
        bridge.events!!.onPlayerReleased()
        assertTrue(nextBeacon().contains("\"viewend\""))
        assertNull(bridge.events)
    }

    @Test
    fun secondMonitorOnTheSamePlayerReplacesTheFirst() {
        val player = Any()
        val first = mainBridge()
        val second = mainBridge()
        PlayerMonitors.monitor(context, player, first, config(), null)
        PlayerMonitors.monitor(context, player, second, config(), null)
        assertEquals(1, first.removeCount)
        assertNotNull(second.events)
    }

    @Test
    fun monitorOffThePlayerThreadIsDisabled() {
        val bridge = mainBridge()
        var handle: Any? = null
        thread { handle = PlayerMonitors.monitor(context, Any(), bridge, config(), null) }.join()
        assertNotNull(handle)
        assertNull(bridge.events)
    }

    @Test
    fun lastActivityStoppedIsHidden() {
        val lifecycle = AppLifecycle(context, android.os.Handler(Looper.getMainLooper()))
        var hidden = 0
        lifecycle.subscribe(LifecycleHandlers(onHidden = { hidden++ }, onUnload = {}, onSuspend = {}))
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val beforeRotation = activity.get()
        val landscape = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        activity.configurationChange(landscape)
        assertTrue("rotation must recreate the activity", activity.get() !== beforeRotation)
        assertEquals(0, hidden)
        activity.pause().stop()
        assertEquals(1, hidden)
        assertTrue(lifecycle.isBackgrounded)
        lifecycle.flushIfBackgrounded()
        assertEquals(2, hidden)
    }
}
