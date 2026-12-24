package io.imagekit.videoanalytics.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private val tsSources = File(System.getProperty("fixturesDir")!!).resolve("../../src")

class WireFormatV1Test {
    private fun a(n: Int) = "a".repeat(n)

    // Expected values come from the TS `truncateBytes`.
    @Test
    fun truncateBytes() {
        assertNull(truncateBytes(null, 256))
        assertEquals(a(256), truncateBytes(a(256), 256))
        assertEquals(a(253) + "…", truncateBytes(a(257), 256))
        assertEquals("é".repeat(126) + "…", truncateBytes("é".repeat(200), 256))
        assertEquals("中".repeat(84) + "…", truncateBytes("中".repeat(100), 256))
        assertEquals("ab", truncateBytes("ab", 3))
        assertEquals("…", truncateBytes("abcd", 3))
    }

    @Test
    fun truncateBytesNeverSplitsAnEmoji() {
        assertEquals(a(252) + "…", truncateBytes(a(252) + "😀b", 256))
        assertEquals(a(251) + "😀", truncateBytes(a(251) + "😀", 256))
        assertEquals(a(250) + "…", truncateBytes(a(250) + "😀😀", 256))
        assertEquals("😀…", truncateBytes("😀😀😀", 10))
    }

    private fun event(name: IKAnalyticsEventName = IKAnalyticsEventName.PLAY, vararg fields: Pair<EventField, Any?>) =
        AnalyticsEvent(name, "e1", "p1", 3, null, 12.0).also { it.apply(AnalyticsEventFields(*fields)) }

    @Test
    fun encodeEventRowTrimsTrailingNulls() {
        assertEquals("""[1767225600123,3,"e1","play",null,12,"p1"]""", jsonStringify(encodeEventRowV1(event(), 1_767_225_600_123.7)))

        val withContext = event(IKAnalyticsEventName.ERROR, EventField.ERROR_CONTEXT to "ctx")
        assertEquals(EVENT_FIELDS_V1.indexOf("error_context") + 1, encodeEventRowV1(withContext, 0.0).size)

        val emptyStrings = event(fields = arrayOf(EventField.ERROR_MESSAGE to "", EventField.AUDIO_CODEC to ""))
        assertEquals(7, encodeEventRowV1(emptyStrings, 0.0).size)
    }

    @Test
    fun encodeEventRowWritesNaNAsNullWithoutTrimmingIt() {
        val e = event(fields = arrayOf(EventField.NEXT_PLAYBACK_ID to "p2", EventField.BITRATE to Double.NaN))
        assertEquals(
            """[null,3,"e1","play",null,12,"p1",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,"p2"]""",
            jsonStringify(encodeEventRowV1(e, Double.NaN)),
        )
        val trailing = event(fields = arrayOf(EventField.PREVIOUS_SESSION_ID to null, EventField.BITRATE to Double.NaN))
        assertEquals(EVENT_FIELDS_V1.indexOf("bitrate") + 1, encodeEventRowV1(trailing, 0.0).size)
    }

    /** Same row and same `JSON.stringify(row).length` as the TS encoder (values from node). */
    @Test
    fun encodeEventRowMatchesTheTSBytes() {
        val e = event(
            IKAnalyticsEventName.ERROR,
            EventField.ERROR_CODE to "X",
            EventField.ERROR_MESSAGE to "Ünïcödé 😀 / \"q\"",
            EventField.PLAYBACK_TIME_INSTANT_MS to 1234.5,
            EventField.VIDEO_SOURCE_URL to "https://ik.imagekit.io/a/b.M3U8?tr=x",
        )
        val json = jsonStringify(encodeEventRowV1(e, 1_767_225_600_123.7))
        assertEquals(
            """[1767225600123,3,"e1","error",null,12,"p1","https://ik.imagekit.io/a/b.M3U8?tr=x","hls",null,null,null,1234.5,null,null,null,null,null,null,null,null,null,"X","Ünïcödé 😀 / \"q\""]""",
            json,
        )
        assertEquals(180, json.length)
    }

    @Test
    fun jsonWritesNumbersLikeJS() {
        val values = listOf(2000.0, -0.0, 0.1, 2.625, 1.0 / 3.0, 1234.5, 1.1e20, 1e21, 1.5e-7, 0.000001, -1e300, 5e-324)
        assertEquals(
            "[2000,0,0.1,2.625,0.3333333333333333,1234.5,110000000000000000000,1e+21,1.5e-7,0.000001,-1e+300,5e-324]",
            jsonStringify(values),
        )
        assertEquals("[null,null]", jsonStringify(listOf(Double.POSITIVE_INFINITY, Double.NaN)))
    }

    @Test
    fun jsonEscapesStringsLikeJS() {
        assertEquals(""""a\"\\\n\u0001/é😀\ud800"""", jsonStringify("a\"\\\n\u0001/é😀\ud800"))
    }

    @Test
    fun contextUsesShortKeys() {
        val context = IKAnalyticsClientContext(
            imagekitId = "ik1",
            sessionId = "s1",
            playerInstanceId = "p1",
            userId = null,
            pageUrl = "",
            deviceDisplayWidth = 390.0,
            deviceDisplayHeight = 844.0,
            deviceDisplayDpr = 3.0,
            userAgent = "ua",
            sessionStartDate = "2026-01-01",
            sessionStartTimeIso = "2026-01-01T00:00:00.000Z",
            playerSoftware = "ExoPlayer",
            playerSoftwareVersion = "2.17.0",
            imagekitPlugin = "imagekit-video-analytics-android",
            imagekitPluginVersion = "0.1.0",
            customDimensions = mapOf("cd_1" to "x"),
            webdriver = null,
        )
        context.playerWidthPixels = 390.0
        context.playerHeightPixels = 219.5
        context.playerAutoplay = false
        context.playerPreload = "auto"
        val encoded = decoded(encodeContextV1(context))
        val expected = decoded(
            mapOf(
                "ik" to "ik1", "s" to "s1", "p" to "p1", "url" to "", "dw" to 390, "dh" to 844, "dpr" to 3, "ua" to "ua",
                "ssd" to "2026-01-01", "sst" to "2026-01-01T00:00:00.000Z", "psw" to "ExoPlayer", "psv" to "2.17.0",
                "ip" to "imagekit-video-analytics-android", "ipv" to "0.1.0", "pw" to 390, "ph" to 219.5, "pa" to false,
                "pp" to "auto", "cd" to mapOf("cd_1" to "x"),
            ),
        )
        assertTrue(render(encoded), jsonEqual(encoded, expected))
        assertEquals("""{"pa":false}""", jsonStringify(mapOf("pa" to encodeContextV1(context)["pa"])))
    }

    /** The field order and key map are read from wire-format-v1.ts, so the two cannot drift apart. */
    @Test
    fun wireTablesMatchTheTSSource() {
        val ts = tsSources.resolve("wire-format-v1.ts").readText()
        val fields = Regex("""^\s*'([a-z_]+)',\s*//\s*\d+""", RegexOption.MULTILINE).findAll(ts).map { it.groupValues[1] }.toList()
        assertEquals(EVENT_FIELDS_V1, fields)
        val keyMapBody = ts.split("CONTEXT_KEY_MAP_V1: Record")[1].split("};")[0]
        val pairs = Regex("""^\s*([a-z]+): '([a-z_]+)',""", RegexOption.MULTILINE).findAll(keyMapBody)
            .map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertEquals(21, pairs.size)
        assertEquals(pairs.toMap(), CONTEXT_KEY_MAP_V1)
        assertEquals("cd", CONTEXT_KEY_MAP_V1_INVERSE["custom_dimensions"])
        assertEquals("sst", CONTEXT_KEY_MAP_V1_INVERSE["session_start_time_iso"])
    }

    @Test
    fun deriveVideoSourceType() {
        assertEquals(VideoSourceType.HLS, deriveVideoSourceType("https://ik.imagekit.io/a/master.M3U8?tr=sr-240_360"))
        assertEquals(VideoSourceType.DASH, deriveVideoSourceType("https://x/a.mpd#t=10"))
        assertEquals(VideoSourceType.MP4, deriveVideoSourceType("https://x/a.mp4"))
        assertEquals(VideoSourceType.WEBM, deriveVideoSourceType("https://x/a.webm?x.mp4"))
        assertEquals(VideoSourceType.OTHER, deriveVideoSourceType("https://x/manifest(format=m3u8-aapl)"))
        assertEquals(VideoSourceType.OTHER, deriveVideoSourceType("https://x/?file=a.mp4"))
        assertEquals(VideoSourceType.OTHER, deriveVideoSourceType("https://x/a.mp4/ik-video.mp4/tr:sr-240"))
    }
}

class JSSemanticsTest {
    @Test
    fun jsRoundRoundsHalvesUp() {
        assertEquals(3.0, jsRound(2.5), 0.0)
        assertEquals(-2.0, jsRound(-2.5), 0.0)
        assertEquals(0.0, jsRound(-0.5), 0.0)
        assertEquals(0.0, jsRound(0.49999999999999994), 0.0)
        assertEquals(1234.0, jsRound(1234.4999), 0.0)
    }

    @Test
    fun isoStringAndSessionStartDate() {
        assertEquals("2026-01-01T00:00:00.000Z", isoString(1_767_225_600_000.0))
        assertEquals("2026-01-01T23:59:59.999Z", isoString(1_767_311_999_999.9))
        assertEquals("1969-12-31T23:59:59.999Z", isoString(-1.0))
        assertEquals("2026-01-01", formatSessionStartDate(1_767_311_999_999.0))
    }

    @Test
    fun randomIdFormat() {
        val id = randomId()
        assertTrue(id, Regex("""^\d{13}-[0-9a-z]{9}$""").matches(id))
    }

    @Test
    fun parseIntBase10() {
        assertEquals(1_767_225_600_000.0, parseIntBase10("1767225600000")!!, 0.0)
        assertEquals(12.0, parseIntBase10(" 12.9abc")!!, 0.0)
        assertNull(parseIntBase10("abc"))
        assertNull(parseIntBase10(""))
    }

    @Test
    fun base64url() {
        assertEquals("", base64urlEncode(ByteArray(0)))
        assertEquals("_-8", base64urlEncode(byteArrayOf(0xFF.toByte(), 0xEF.toByte())))
        assertEquals("aGVsbG8gd29ybGQ", base64urlEncode("hello world".toByteArray()))
    }
}
