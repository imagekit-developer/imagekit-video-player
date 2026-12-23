package io.imagekit.videoanalytics.exoplayer2

import android.os.Looper
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Stands in for ingest: decodes every beacon it receives. Also serves 404 for anything else. */
class BeaconServer : AutoCloseable {
    private val beacons = LinkedBlockingQueue<JSONObject>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val query = exchange.requestURI.rawQuery
            if (exchange.requestURI.path == "/b" && query != null) {
                val d = query.split("&").first { it.startsWith("d=") }.removePrefix("d=")
                val json = GZIPInputStream(ByteArrayInputStream(Base64.getUrlDecoder().decode(d))).readBytes()
                beacons.add(JSONObject(json.toString(Charsets.UTF_8)))
                exchange.sendResponseHeaders(204, -1)
            } else {
                exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
        }
        start()
    }

    val baseUrl = "http://127.0.0.1:${server.address.port}"
    val ingestUrl = "$baseUrl/b"

    /** Every row sent up to and including the batch flushed at dispose (or release), in order. */
    fun rowsUntilDisposed(): List<Row> {
        val rows = ArrayList<Row>()
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            val beacon = beacons.poll(10, TimeUnit.SECONDS) ?: error("no dispose beacon; rows so far: ${rows.map { it.event }}")
            val e = beacon.getJSONArray("e")
            for (i in 0 until e.length()) rows.add(Row(e.getJSONArray(i)))
            if (beacon.getString("r") == "dispose") return rows
        }
    }

    override fun close() {
        server.stop(0)
    }
}

/** One positional row (wire format v1). */
class Row(private val values: JSONArray) {
    val event: String get() = values.getString(3)

    /** By wire position; see `EVENT_FIELDS_V1`. */
    fun at(index: Int): Any? = if (index < values.length() && !values.isNull(index)) values.get(index) else null

    val videoSourceUrl get() = at(7) as String?
    val viewEndReason get() = at(24) as String?
    val errorCode get() = at(22) as String?
    val errorContext get() = at(32) as String?
}

/** Event names without the periodic `timeupdate` rows. */
fun List<Row>.events(): List<String> = map { it.event }.filter { it != "timeupdate" }
