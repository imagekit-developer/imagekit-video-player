package io.imagekit.videoanalyticsdemo

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import io.imagekit.videoanalytics.InternalImageKitApi
import io.imagekit.videoanalytics.internal.AnalyticsLogListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogLine(val time: String, val level: Char, val message: String) {
    /** `event play`, `beacon pagehide: 3 events, …`; the event's fields follow in [message]. */
    val summary: String get() = message.substringBefore(" AnalyticsEvent(").take(120)
}

private const val MAX_LINES = 1000

/**
 * The SDK's own log (every event and beacon when debug logging is on, warnings always), taken straight from
 * the SDK rather than from Logcat, which many phones filter.
 */
object EventLog {
    val lines = mutableStateListOf<LogLine>()
    private val main = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @OptIn(InternalImageKitApi::class)
    fun start() {
        AnalyticsLogListener.onLog = { isWarning, message ->
            val at = Date()
            main.post {
                lines.add(LogLine(timeFormat.format(at), if (isWarning) 'W' else 'I', message))
                if (lines.size > MAX_LINES) lines.removeRange(0, lines.size - MAX_LINES)
            }
        }
    }

    fun clear() {
        lines.clear()
    }
}
