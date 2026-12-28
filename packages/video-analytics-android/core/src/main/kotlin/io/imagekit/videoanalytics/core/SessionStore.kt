// The analytics session, persisted in host storage.
// Rotates on 60-min inactivity OR 24-h hard cap (whichever comes first).
package io.imagekit.videoanalytics.core

import java.lang.ref.WeakReference
import java.util.WeakHashMap

private const val SESSION_STORAGE_KEY = "ik_analytics_session_id"
private const val SESSION_START_KEY = "ik_analytics_session_start"
private const val SESSION_LAST_ACTIVITY_KEY = "ik_analytics_session_last_activity"

/** `new Date(ts).toISOString().slice(0, 10)`. */
internal fun formatSessionStartDate(ts: Double): String = isoString(ts).substring(0, 10)

/**
 * `new Date(ts).toISOString()`: UTC, milliseconds, `Z`. Computed by hand: `java.time` needs Android
 * API 26, and `SimpleDateFormat` depends on the device locale.
 */
fun isoString(ts: Double): String {
    val ms = ts.toLong()
    val days = floorDiv(ms, 86_400_000L)
    val msOfDay = ms - days * 86_400_000L
    // Civil date from days since 1970-01-01 (Howard Hinnant's algorithm).
    val z = days + 719_468
    val era = floorDiv(z, 146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    return "%04d-%02d-%02dT%02d:%02d:%02d.%03dZ".format(
        java.util.Locale.ROOT,
        year, month, day,
        msOfDay / 3_600_000, msOfDay / 60_000 % 60, msOfDay / 1000 % 60, msOfDay % 1000,
    )
}

/** `Math.floorDiv`, which Android only has from API 24. */
private fun floorDiv(a: Long, b: Long): Long {
    val q = a / b
    return if ((a % b != 0L) && ((a < 0) != (b < 0))) q - 1 else q
}

/** `parseInt(s, 10)`: leading whitespace, an optional sign, then digits up to the first non-digit. */
internal fun parseIntBase10(s: String): Double? {
    var rest = s.trimStart()
    var sign = 1.0
    if (rest.startsWith("-") || rest.startsWith("+")) {
        if (rest[0] == '-') sign = -1.0
        rest = rest.substring(1)
    }
    val digits = rest.takeWhile { it in '0'..'9' }
    if (digits.isEmpty()) return null
    return sign * digits.toDouble()
}

data class SessionIdentity(
    val sessionId: String,
    val sessionStartTimeMs: Double,
    val sessionStartDate: String,
)

data class SessionResolution(
    val identity: SessionIdentity,
    val rotated: Boolean,
)

// One store per storage object, so trackers sharing a storage throttle activity writes together.
// Weak keys, as the TS `WeakMap`: the registry does not keep a storage alive.
private val sessionStores = WeakHashMap<KeyValueStorage, SessionStore>()

fun sessionStoreFor(storage: KeyValueStorage): SessionStore =
    synchronized(sessionStores) { sessionStores.getOrPut(storage) { SessionStore(storage) } }

class SessionStore internal constructor(storage: KeyValueStorage) {
    // Weak so the registry's value does not keep its own key alive.
    private val storage = WeakReference(storage)

    // Storage is the source of truth across launches; this only throttles writes.
    private var lastActivityWriteMs = 0.0

    private fun safeGet(key: String): String? = storage.get()?.getItem(key)

    private fun safeSet(key: String, value: String) {
        storage.get()?.setItem(key, value)
    }

    private fun touchSessionActivity(now: Double, force: Boolean = false) {
        if (!force && lastActivityWriteMs != 0.0 && now - lastActivityWriteMs < ANALYTICS_SESSION_ACTIVITY_THROTTLE_MS) {
            return
        }
        safeSet(SESSION_LAST_ACTIVITY_KEY, jsNumberString(now))
        lastActivityWriteMs = now
    }

    private fun startSession(now: Double, rotated: Boolean): SessionResolution {
        val newId = randomId()
        safeSet(SESSION_STORAGE_KEY, newId)
        safeSet(SESSION_START_KEY, jsNumberString(now))
        safeSet(SESSION_LAST_ACTIVITY_KEY, jsNumberString(now))
        lastActivityWriteMs = now
        return SessionResolution(SessionIdentity(newId, now, formatSessionStartDate(now)), rotated)
    }

    /** Returns the active session, rotating on inactivity timeout or max-age cap. */
    fun resolve(now: Double): SessionResolution {
        val existingId = safeGet(SESSION_STORAGE_KEY)
        val existingStart = safeGet(SESSION_START_KEY)?.let(::parseIntBase10)
        val existingLastActivity = safeGet(SESSION_LAST_ACTIVITY_KEY)?.let(::parseIntBase10)

        val hasValidSession = !existingId.isNullOrEmpty() && existingStart != null
        val ageExceeded = hasValidSession && now - existingStart!! > ANALYTICS_SESSION_MAX_AGE_MS

        if (hasValidSession && !ageExceeded) {
            val hasActivity = existingLastActivity != null
            if (!hasActivity || now - existingLastActivity!! <= ANALYTICS_SESSION_INACTIVITY_TIMEOUT_MS) {
                // A session without an activity record (legacy client) is seeded rather than rotated.
                touchSessionActivity(now, force = !hasActivity)
                return SessionResolution(
                    SessionIdentity(existingId!!, existingStart!!, formatSessionStartDate(existingStart)),
                    rotated = false,
                )
            }
        }

        return startSession(now, hasValidSession)
    }
}
