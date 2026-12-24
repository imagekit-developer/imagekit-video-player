// Golden-fixture runner, ported from video-analytics-core/test/run-fixtures.ts: feeds each scenario in
// test/fixtures/*.json through the real tracker on a virtual clock, rebuilds the per-view metrics the
// way ClickHouse and the dashboard do, and compares them, and the rows sent, with the fixture.
// Rules: video-analytics-core/test/fixtures/README.md.
package io.imagekit.videoanalytics.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

private const val TICK_MS = 250.0
private const val DRAIN_MS = 6000.0

/** 2026-01-01T00:00:00Z */
private const val EPOCH_MS = 1_767_225_600_000.0
private const val DEFAULT_SOURCE = "https://ik.imagekit.io/demo/sample.mp4"

private val fixturesDirectory = File(System.getProperty("fixturesDir") ?: error("fixturesDir system property not set"))

/** One file per section of SCENARIOS-SPEC.md, in its order; each holds an array of scenarios. */
private val fixtureFiles = listOf("views.json", "playing-time.json", "rebuffering.json", "seeking.json", "lifecycle.json")

private typealias Json = Map<String, Any?>

private class FixtureSignal(json: Json) {
    val t = json["t"] as Double
    val type = json["type"] as String
    val src = json["src"] as String?
    val to = json["to"] as Double?
    val from = json["from"] as Double?
    val code = json["code"] as String?
    val bitrate = json["bitrate"] as Double?
    val rate = json["rate"] as Double?
    val catchUp = json["catchUp"] as Boolean?
    val width = json["width"] as Double?
    val height = json["height"] as Double?
}

private class FixturePlayerOptions(json: Json?) {
    val sourceUrl = json?.get("sourceUrl") as String?
    val durationMs = json?.get("durationMs") as Double?
    val bitrate = json?.get("bitrate") as Double?
    val playheadStepMs = json?.get("playheadStepMs") as Double?
}

@Suppress("UNCHECKED_CAST")
private class Fixture(json: Json) {
    val id = json["id"] as String
    val title = json["title"] as String
    val player = FixturePlayerOptions(json["player"] as Json?)
    val signals = (json["signals"] as List<Json>).map(::FixtureSignal)
    val expected = json["expected"] as List<Json>

    /** Every row the tracker sent, normalized (see `fixtureRows`). */
    val rows = json["rows"] as List<Json>?
    val knownBug = json["knownBug"] as String?
}

@Suppress("UNCHECKED_CAST")
private fun loadFixtures(name: String): List<Fixture> =
    (parseJson(File(fixturesDirectory, name).readText()) as List<Json>).map(::Fixture)

private fun viewDefaults(): Json = linkedMapOf(
    "attempt" to true,
    "started" to true,
    "exitedBeforeStart" to false,
    "startupFailure" to false,
    "rebufferCount" to 0.0,
    "rebufferMs" to 0.0,
    "seekCount" to 0.0,
    "seekMs" to 0.0,
    "errors" to emptyList<String>(),
    "endReason" to "navigation",
    "bitrate" to null,
    "renditionChanges" to 0.0,
)

// Virtual time: the tracker's clock and its timers

private class VirtualTimer(val id: Int, var at: Double, var seq: Int, val fn: () -> Unit, val every: Double?)

private class VirtualTime {
    var now = 0.0
    private var seq = 0
    private var nextId = 1
    private val timers = HashMap<Int, VirtualTimer>()

    fun add(fn: () -> Unit, delayMs: Double, every: Double? = null): Int {
        val id = nextId++
        val delay = if (delayMs.isNaN()) 0.0 else maxOf(0.0, delayMs)
        timers[id] = VirtualTimer(id, now + delay, seq++, fn, every)
        return id
    }

    fun cancel(id: Int) {
        timers.remove(id)
    }

    fun runUntil(t: Double) {
        while (true) {
            var next: VirtualTimer? = null
            for (timer in timers.values) {
                if (timer.at > t) continue
                val n = next
                if (n != null && !(timer.at < n.at || (timer.at == n.at && timer.seq < n.seq))) continue
                next = timer
            }
            if (next == null) break
            now = next.at
            val every = next.every
            if (every != null && every != 0.0) {
                next.at += every
                next.seq = seq++
            } else {
                timers.remove(next.id)
            }
            next.fn()
        }
        now = t
    }
}

// Fake player: a playhead that advances 1 ms per ms (× rate) while playing

private class FakePlayer(private val vt: VirtualTime, opts: FixturePlayerOptions) : AnalyticsPlayer {
    override val software = "fixture"
    override val softwareVersion = "1"
    var sourceUrl = opts.sourceUrl ?: DEFAULT_SOURCE
    var durationMs = opts.durationMs ?: 60000.0
    var currentBitrate = opts.bitrate
    private val playheadStepMs = opts.playheadStepMs ?: 0.0
    private var listener: ((PlayerSignal) -> Unit)? = null
    private var rate = 1.0
    private var basePlayheadMs = 0.0
    private var advancingSince: Double? = null
    private var tickTimer: Int? = null
    private var seeking = false
    private var resumeAfterSeek = false

    override fun subscribe(listener: (PlayerSignal) -> Unit): () -> Unit {
        this.listener = listener
        return { this.listener = null }
    }

    fun emit(signal: PlayerSignal) {
        listener?.invoke(signal)
    }

    private fun playheadMs(): Double = basePlayheadMs + (advancingSince?.let { (vt.now - it) * rate } ?: 0.0)

    /** What the player reports: some players update `currentTime` only in steps. */
    private fun reportedPlayheadMs(): Double {
        val ms = playheadMs()
        return if (playheadStepMs != 0.0) Math.floor(ms / playheadStepMs) * playheadStepMs else ms
    }

    private val advancing get() = advancingSince != null

    fun start() {
        if (advancingSince != null) return
        advancingSince = vt.now
        tickTimer = vt.add({ emit(PlayerSignal.Timeupdate) }, TICK_MS, every = TICK_MS)
    }

    fun stop() {
        if (advancingSince == null) return
        basePlayheadMs = playheadMs()
        advancingSince = null
        tickTimer?.let(vt::cancel)
        tickTimer = null
    }

    fun load(src: String) {
        stop()
        sourceUrl = src
        basePlayheadMs = 0.0
    }

    fun seekTo(targetMs: Double) {
        if (!seeking) resumeAfterSeek = advancing
        seeking = true
        stop()
        basePlayheadMs = targetMs
    }

    /** A pause during a seek, which bindings drop: playback stays stopped after `seeked`. */
    fun pauseWhileSeeking() {
        resumeAfterSeek = false
    }

    fun seekDone() {
        seeking = false
        if (resumeAfterSeek) start()
    }

    fun setRate(rate: Double) {
        val wasAdvancing = advancing
        stop()
        this.rate = rate
        if (wasAdvancing) start()
    }

    var width = 960.0
    var height = 540.0

    override fun getUiContext() = PlayerUiContext(width = width, height = height, autoplay = false, preload = "metadata")
    override fun getSnapshot() = PlaybackSnapshot(duration = durationMs / 1000)
    override fun getCurrentTime(): Double = reportedPlayheadMs() / 1000
    override fun getPlaybackRate(): Double = rate
    override fun getBitrate(): Double? = currentBitrate
    override fun resetSourceState() {}
}

// Platform fakes

/** One sent row, keyed by its `EVENT_FIELDS_V1` names (null positions left out), plus the batch's session id. */
private typealias Ev = Map<String, Any?>

private class MemoryStorage : KeyValueStorage {
    private val memory = HashMap<String, String>()
    override fun getItem(key: String) = memory[key]
    override fun setItem(key: String, value: String) {
        memory[key] = value
    }

    override fun removeItem(key: String) {
        memory.remove(key)
    }
}

private class VirtualClock(private val vt: VirtualTime) : AnalyticsClock {
    override fun now() = EPOCH_MS + vt.now
    override fun monotonicNow() = vt.now
    override fun schedule(fn: () -> Unit, delayMs: Double): () -> Unit {
        val id = vt.add(fn, delayMs)
        return { vt.cancel(id) }
    }
}

private class FixtureLifecycle : AnalyticsLifecycle {
    var handlers: LifecycleHandlers? = null
    override fun subscribe(handlers: LifecycleHandlers): () -> Unit {
        this.handlers = handlers
        return { this.handlers = null }
    }
}

private class RecordingTransport : AnalyticsTransport {
    override val supportsCompression = true
    val events = ArrayList<Ev>()
    val decodeFailures = ArrayList<String>()

    /** The closing step being applied (`unload at 3500`), during which every batch must be kept alive. */
    var closingStep: String? = null

    /** Batches a closing step sent without a reason the web transport keeps alive. */
    val flushProblems = ArrayList<String>()

    /** Beacons are compared as decoded JSON: the request is serialized and read back. */
    override fun send(
        request: IKAnalyticsIngestRequestV1,
        options: AnalyticsSendOptions,
        completion: (Result<SentBeacon>) -> Unit,
    ) {
        closingStep?.let { step ->
            if (request.r !in keepaliveReasons) flushProblems.add("$step: a batch went out as \"${request.r}\", not kept alive")
        }
        try {
            @Suppress("UNCHECKED_CAST")
            events.addAll(decodeRows(parseJson(jsonStringify(request.jsonObject)) as Json))
        } catch (e: Exception) {
            decodeFailures.add(e.toString())
        }
        completion(Result.success(SentBeacon(jsonBytes = 0, urlBytes = 0, gzipped = true)))
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeRows(request: Json): List<Ev> {
        val context = request["c"] as Json
        return (request["e"] as List<List<Any?>>).map { row ->
            val ev = linkedMapOf<String, Any?>(
                "session_id" to context["s"],
                "player_width_pixels" to context["pw"],
                "player_height_pixels" to context["ph"],
            )
            EVENT_FIELDS_V1.forEachIndexed { i, field -> if (i < row.size && row[i] != null) ev[field] = row[i] }
            ev
        }
    }
}

private class FixturePlatform(vt: VirtualTime) : AnalyticsPlatform {
    override val clock: AnalyticsClock = VirtualClock(vt)
    override val storage: KeyValueStorage = MemoryStorage()
    val fixtureLifecycle = FixtureLifecycle()
    val recordingTransport = RecordingTransport()
    val warnings = ArrayList<String>()
    override val lifecycle: AnalyticsLifecycle get() = fixtureLifecycle
    override val transport: AnalyticsTransport get() = recordingTransport

    override fun log(level: AnalyticsLogLevel, message: String, data: Any?) {
        if (level == AnalyticsLogLevel.WARN) warnings.add(if (data == null) message else "$message: $data")
    }

    override fun getDeviceContext() = DeviceContext(
        pageUrl = "https://example.com/",
        deviceDisplayWidth = 1920.0,
        deviceDisplayHeight = 1080.0,
        deviceDisplayDpr = 1.0,
        userAgent = "fixture",
    )

    override fun getPageLoadTimeMs(initMonotonicMs: Double): Double = 0.0
}

// One fixture run

private class RunOutput(val events: List<Ev>, val warnings: List<String>, val flushProblems: List<String>)

private val closingSteps = setOf("unload", "suspend", "hidden", "dispose", "tracker_dispose")
private val keepaliveReasons = setOf("pagehide", "visibility_hidden", "dispose")

private fun runFixture(fx: Fixture): RunOutput {
    val vt = VirtualTime()
    val platform = FixturePlatform(vt)
    val player = FakePlayer(vt, fx.player)
    val tracker = createAnalyticsTracker(
        AnalyticsTrackerOptions(
            config = AnalyticsTrackerUserConfig(userId = "fixture"),
            imagekitId = "fixture",
            player = player,
            platform = platform,
            integration = AnalyticsIntegration(name = "fixture", version = "1"),
        ),
    )
    player.emit(PlayerSignal.PlayerReady)

    for (s in fx.signals) {
        vt.runUntil(s.t)
        val transport = platform.recordingTransport
        transport.closingStep = if (s.type in closingSteps) "${s.type} at ${s.t.toLong()}" else null
        applySignal(s, player, tracker, platform.fixtureLifecycle)
        transport.closingStep = null
    }
    player.stop()
    vt.runUntil(vt.now + DRAIN_MS)
    val decodeWarnings = platform.recordingTransport.decodeFailures.map { "beacon not JSON: $it" }
    return RunOutput(
        platform.recordingTransport.events,
        platform.warnings + decodeWarnings,
        platform.recordingTransport.flushProblems,
    )
}

private fun applySignal(s: FixtureSignal, player: FakePlayer, tracker: AnalyticsTrackerHandle, lifecycle: FixtureLifecycle) {
    when (s.type) {
        "load_start" -> {
            player.load(s.src ?: player.sourceUrl)
            player.emit(PlayerSignal.LoadStart(player.sourceUrl))
        }
        "play" -> player.emit(PlayerSignal.Play(s.catchUp ?: false))
        "playing" -> {
            player.start()
            player.emit(PlayerSignal.Playing)
        }
        "pause" -> {
            player.stop()
            player.emit(PlayerSignal.Pause)
        }
        "waiting" -> {
            player.stop()
            player.emit(PlayerSignal.Waiting)
        }
        "seeking" -> {
            player.seekTo(s.to ?: 0.0)
            player.emit(PlayerSignal.Seeking(fromTime = s.from?.let { it / 1000 }))
        }
        "jump" -> player.seekTo(s.to ?: 0.0)
        "pause_while_seeking" -> player.pauseWhileSeeking()
        "seeked" -> {
            player.seekDone()
            player.emit(PlayerSignal.Seeked)
        }
        "ended" -> {
            player.stop()
            player.emit(PlayerSignal.Ended)
        }
        "error" -> {
            player.stop()
            player.emit(PlayerSignal.Error(AnalyticsErrorInfo(code = s.code ?: "fixture_error")))
        }
        "rendition_change" -> {
            player.currentBitrate = s.bitrate
            player.emit(PlayerSignal.RenditionChange)
        }
        "rate" -> player.setRate(s.rate ?: 1.0)
        "resize" -> {
            player.width = s.width ?: player.width
            player.height = s.height ?: player.height
        }
        "report_error" -> tracker.reportError(AnalyticsErrorInfo(code = s.code ?: "fixture_reported"))
        "unload" -> lifecycle.handlers?.onUnload?.invoke()
        "suspend" -> lifecycle.handlers?.onSuspend?.invoke()
        "hidden" -> lifecycle.handlers?.onHidden?.invoke()
        "dispose" -> {
            player.stop()
            player.emit(PlayerSignal.Dispose)
        }
        "tracker_dispose" -> tracker.dispose()
        "restore", "visible", "idle" -> {}
        else -> error("unknown fixture signal \"${s.type}\"")
    }
}

// Metrics, as playback_agg_mv + dashboard queries compute them

/** Views by `playback_id`, in the order each first appears. */
private fun groupByPlayback(events: List<Ev>): List<List<Ev>> {
    val views = LinkedHashMap<String, MutableList<Ev>>()
    for (e in events) {
        val id = e["playback_id"] as? String
        if (id.isNullOrEmpty()) continue
        views.getOrPut(id) { ArrayList() }.add(e)
    }
    return views.values.toList()
}

/** `typeof v === 'number' && isFinite(v) ? v : 0` */
private fun num(v: Any?): Double = if (v is Double && !v.isNaN() && !v.isInfinite()) v else 0.0

private fun metricsFor(evs: List<Ev>): Json {
    fun of(name: String) = evs.filter { it["event"] == name }
    val started = of("viewstarted").isNotEmpty()
    val hasPlay = of("play").isNotEmpty()
    val errors = of("error").map { (it["error_code"] as? String) ?: "" }.filter { it.isNotEmpty() }
    val viewstarted = of("viewstarted").firstOrNull()
    // Dashboard startup queries skip warm-resume views (is_resumed_playback = previous_session_id != '').
    val resumed = evs.any { !(it["previous_session_id"] as? String).isNullOrEmpty() }
    var bitrateWeight = 0.0
    var bitrateSum = 0.0
    for (e in evs) {
        if (num(e["bitrate"]) > 0 && num(e["played_delta_ms"]) > 0) {
            bitrateSum += num(e["bitrate"]) * num(e["played_delta_ms"])
            bitrateWeight += num(e["played_delta_ms"])
        }
    }
    val endReasons = of("viewend").map { (it["view_end_reason"] as? String) ?: "" }.sorted()
    val startupMs =
        viewstarted?.let { vs -> if (!resumed && vs["video_startup_time_ms"] != null) num(vs["video_startup_time_ms"]) else null }
    return linkedMapOf(
        "attempt" to (hasPlay || started || errors.isNotEmpty()),
        "started" to started,
        "exitedBeforeStart" to (hasPlay && !started && errors.isEmpty()),
        "startupFailure" to (!started && errors.isNotEmpty()),
        "startupMs" to startupMs,
        "playingMs" to evs.fold(0.0) { acc, e -> maxOf(acc, num(e["playing_time_ms"])) },
        "rebufferCount" to of("rebufferend").size.toDouble(),
        "rebufferMs" to of("rebufferend").sumOf { num(it["rebuffer_duration_ms"]) },
        "seekCount" to of("seeked").size.toDouble(),
        "seekMs" to of("seeked").sumOf { num(it["seek_time_ms"]) },
        "errors" to errors,
        "endReason" to (endReasons.lastOrNull() ?: ""),
        "bitrate" to (if (bitrateWeight > 0) jsRound(bitrateSum / bitrateWeight) else null),
        "renditionChanges" to of("renditionchange").size.toDouble(),
    )
}

/** `videochange` is the old view's link record to the next view, sent right after its viewend. */
private val allowedAfterViewEnd = setOf("videochange")

private fun invariantViolations(views: List<List<Ev>>): List<String> {
    val out = ArrayList<String>()
    views.forEachIndexed { index, evs ->
        val v = "view ${index + 1}"
        fun name(e: Ev) = (e["event"] as? String) ?: ""
        val endAt = evs.indexOfFirst { name(it) == "viewend" }
        if (endAt >= 0) {
            val after = evs.drop(endAt + 1).filter { name(it) !in allowedAfterViewEnd }
            if (after.isNotEmpty()) {
                out.add("$v: ${after.size} event(s) after viewend (${after.joinToString(", ") { name(it) }})")
            }
        }
        fun count(n: String) = evs.count { name(it) == n }
        if (count("viewend") > 1) out.add("$v: ${count("viewend")} viewend")
        if (count("viewstarted") > 1) out.add("$v: ${count("viewstarted")} viewstarted")
        val sessions = evs.map { (it["session_id"] as? String) ?: "" }.toSet()
        if (sessions.size > 1) out.add("$v: events split across ${sessions.size} session_ids")
        var open = false
        for (e in evs) {
            if (name(e) == "rebufferstart") {
                if (open) out.add("$v: rebufferstart while one is open")
                open = true
            } else if (name(e) == "rebufferend") {
                if (!open) out.add("$v: rebufferend without rebufferstart")
                open = false
            }
        }
        if (open) out.add("$v: rebufferstart never closed")
        var playing = false
        for (e in evs) {
            if (name(e) == "playing") {
                playing = true
            } else if (name(e) in listOf("pause", "ended", "error")) {
                playing = false
            } else if (name(e) == "timeupdate" && !playing) {
                out.add("$v: timeupdate while not playing")
            }
            if (name(e) == "timeupdate" && !(num(e["played_delta_ms"]) > 0)) {
                out.add("$v: timeupdate with nothing played")
            }
        }
        var last = -1.0
        for (e in evs) {
            val n = e["playing_time_ms"] as? Double ?: continue
            if (n < last) out.add("$v: playing_time_ms went down ($last → $n)")
            last = n
        }
    }
    return out
}

// Rows: every row sent, normalized so runs and platforms compare equal

private val rowIdFields = mapOf(
    "next_playback_id" to "v",
    "previous_playback_id" to "v",
    "previous_session_id" to "s",
)
private val rowOmitted = setOf("event_time", "event_order", "event_id", "event", "playback_id")

// Sent once per batch; kept only when they change from the previous row, starting from the player's 960 × 540.
private val rowPlayerStart = mapOf("player_width_pixels" to 960.0, "player_height_pixels" to 540.0)

// Constant within a view, so kept only when they change, to keep the rows short.
private val rowMediaFields = setOf(
    "video_source_url",
    "video_source_type",
    "video_width_pixels",
    "video_height_pixels",
    "video_total_duration_ms",
    "video_upscale_percentage",
    "video_downscale_percentage",
    "audio_codec",
    "video_codec",
)

private fun fixtureRows(events: List<Ev>): List<Json> {
    val aliases = HashMap<String, String>()
    val counts = hashMapOf("v" to 0, "s" to 0)
    fun alias(kind: String, id: Any?): String {
        if (id !is String || id.isEmpty()) return "-"
        return aliases.getOrPut("$kind:$id") {
            counts[kind] = counts[kind]!! + 1
            "$kind${counts[kind]}"
        }
    }
    val lastMedia = HashMap<String, MutableMap<String, String>>()
    val lastPlayer = HashMap<String, Any?>(rowPlayerStart)

    return events.map { e ->
        val view = alias("v", e["playback_id"])
        val media = lastMedia.getOrPut(view) { HashMap() }
        val row = linkedMapOf<String, Any?>(
            "t" to num(e["event_time"]) - EPOCH_MS,
            "view" to view,
            "session" to alias("s", e["session_id"]),
            "order" to e["event_order"],
            "event" to e["event"],
        )
        for (field in EVENT_FIELDS_V1) {
            if (field in rowOmitted) continue
            val value = e[field] ?: continue
            val shown: Any = rowIdFields[field]?.let { alias(it, value) } ?: value
            if (field in rowMediaFields) {
                val key = jsonStringify(listOf(shown))
                if (media[field] == key) continue
                media[field] = key
            }
            row[field] = shown
        }
        for (field in rowPlayerStart.keys) {
            if (jsonEqual(e[field], lastPlayer[field])) continue
            lastPlayer[field] = e[field]
            row[field] = e[field]
        }
        row
    }
}

/** Deep equality of decoded JSON values; a missing value equals null. */
internal fun jsonEqual(a: Any?, b: Any?): Boolean = when {
    a == null || b == null -> a == null && b == null
    a is String && b is String -> a == b
    a is Double && b is Double -> a == b
    a is Boolean && b is Boolean -> a == b
    a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { jsonEqual(a[it], b[it]) }
    a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.all { (k, v) -> jsonEqual(v, b[k]) }
    else -> false
}

/** Kotlin values as the JSON reader decodes them, so both sides of a comparison have the same types. */
internal fun decoded(value: Any?): Any? = (parseJson(jsonStringify(listOf(value))) as List<*>)[0]

/** JSON with sorted keys, for failure messages. */
internal fun render(value: Any?): String = jsonStringify(sortKeys(value))

private fun sortKeys(value: Any?): Any? = when (value) {
    is Map<*, *> -> value.entries.sortedBy { it.key as String }.associateTo(LinkedHashMap()) { it.key to sortKeys(it.value) }
    is List<*> -> value.map(::sortKeys)
    else -> value
}

private fun diffRows(expected: List<Json>?, actual: List<Json>): List<String> {
    if (expected == null) return listOf("rows: none in the fixture")
    val shared = minOf(expected.size, actual.size)
    val at = (0 until shared).firstOrNull { !jsonEqual(expected[it], actual[it]) }
    if (at == null && expected.size == actual.size) return emptyList()
    val i = at ?: shared
    return listOf(
        "rows: row ${i + 1} differs (${expected.size} rows expected, ${actual.size} sent)",
        "  expected: ${if (i < expected.size) render(expected[i]) else "(none)"}",
        "  sent:     ${if (i < actual.size) render(actual[i]) else "(none)"}",
    )
}

private fun diffViews(expected: List<Json>, actual: List<Json>): List<String> {
    val out = ArrayList<String>()
    if (expected.size != actual.size) out.add("views: expected ${expected.size}, got ${actual.size}")
    for (i in 0 until minOf(expected.size, actual.size)) {
        val want = decoded(viewDefaults() + expected[i]) as Json
        for (key in want.keys.sorted()) {
            if (!jsonEqual(want[key], actual[i][key])) {
                out.add("view ${i + 1} $key: expected ${render(want[key])}, got ${render(actual[i][key])}")
            }
        }
    }
    return out
}

class FixtureRunnerTest {
    @Suppress("UNCHECKED_CAST")
    private fun runFile(name: String, expectedCount: Int) {
        val fixtures = loadFixtures(name)
        assertEquals("$name: fixture count", expectedCount, fixtures.size)
        val failures = ArrayList<String>()
        for (fx in fixtures) {
            val output = runFixture(fx)
            val views = groupByPlayback(output.events)
            val actual = views.map { decoded(metricsFor(it)) as Json }
            val sentRows = fixtureRows(output.events).map { decoded(it) as Json }
            // A known bug's rows are wrong by definition, so it has none.
            val rowProblems = if (fx.knownBug != null) emptyList() else diffRows(fx.rows, sentRows)
            val problems = diffViews(fx.expected, actual) +
                invariantViolations(views) +
                output.warnings.map { "warning: $it" } +
                output.flushProblems +
                rowProblems
            if (fx.knownBug != null) {
                if (problems.isEmpty()) {
                    failures.add("${fx.id} ${fx.title}: passes now; remove \"knownBug\" from the fixture (${fx.knownBug})")
                }
                continue
            }
            problems.forEach { failures.add("${fx.id} ${fx.title}: $it") }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun views() = runFile("views.json", 11)

    @Test
    fun playingTime() = runFile("playing-time.json", 8)

    @Test
    fun rebuffering() = runFile("rebuffering.json", 8)

    @Test
    fun seeking() = runFile("seeking.json", 10)

    @Test
    fun lifecycle() = runFile("lifecycle.json", 14)

    @Test
    fun fixtureFilesAreAllRun() {
        val onDisk = fixturesDirectory.list()!!.filter { it.endsWith(".json") }.toSet()
        assertEquals(fixtureFiles.toSet(), onDisk)
        assertEquals(51, fixtureFiles.sumOf { loadFixtures(it).size })
    }

    /** The TS runner replaces the global timers; here the sources are checked for any timer that bypasses `clock.schedule`. */
    @Test
    fun coreSchedulesOnlyThroughTheClock() {
        val sources = File(System.getProperty("coreSourcesDir") ?: error("coreSourcesDir system property not set"))
        val files = sources.walkTopDown().filter { it.extension == "kt" }.toList()
        assertFalse(files.isEmpty())
        val patterns = listOf(
            """(?<![A-Za-z])Thread\b""",
            """(?<![A-Za-z])Timer\b""",
            """(?<![A-Za-z])Handler\b""",
            """Executor""",
            """java\.util\.concurrent""",
            """\.sleep\(""",
            """(?<![A-Za-z])delay\(""",
        ).map(::Regex)
        for (file in files) {
            val text = file.readText()
            for (pattern in patterns) {
                if (pattern.containsMatchIn(text)) fail("${file.name} matches ${pattern.pattern}; timers must go through clock.schedule")
            }
        }
    }
}
