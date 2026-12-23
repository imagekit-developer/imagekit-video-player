package io.imagekit.videoanalytics.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * `JSON.stringify` for the values the core builds: `null`, `Boolean`, numbers, `String`, `List` and
 * string-keyed `Map` (written in iteration order, as a JS object keeps insertion order).
 */
fun jsonStringify(value: Any?): String = StringBuilder().also { writeJson(it, value) }.toString()

private fun writeJson(out: StringBuilder, value: Any?) {
    when (value) {
        null -> out.append("null")
        is Boolean -> out.append(value)
        is Number -> out.append(if (value.toDouble().isFinite()) jsonNumberString(value.toDouble()) else "null")
        is String -> writeJsonString(out, value)
        is Map<*, *> -> {
            out.append('{')
            var first = true
            for ((k, v) in value) {
                if (!first) out.append(',')
                first = false
                writeJsonString(out, k as String)
                out.append(':')
                writeJson(out, v)
            }
            out.append('}')
        }
        is List<*> -> {
            out.append('[')
            value.forEachIndexed { i, v ->
                if (i > 0) out.append(',')
                writeJson(out, v)
            }
            out.append(']')
        }
        else -> throw IllegalArgumentException("not JSON: ${value::class.java.name}")
    }
}

private const val HEX = "0123456789abcdef"

/** Well-formed `JSON.stringify` escaping: lone surrogates are written as `\uXXXX`, other text as is. */
private fun writeJsonString(out: StringBuilder, s: String) {
    out.append('"')
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\b' -> out.append("\\b")
            c == '\u000C' -> out.append("\\f")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' -> appendUnicodeEscape(out, c)
            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                out.append(c).append(s[i + 1])
                i++
            }
            c.isSurrogate() -> appendUnicodeEscape(out, c)
            else -> out.append(c)
        }
        i++
    }
    out.append('"')
}

private fun appendUnicodeEscape(out: StringBuilder, c: Char) {
    val code = c.code
    out.append("\\u")
    for (shift in intArrayOf(12, 8, 4, 0)) out.append(HEX[(code shr shift) and 0xF])
}

/**
 * A finite number as JS `Number.prototype.toString` writes it: the shortest digits that read back as
 * the same double, in plain notation from 1e-6 up to 1e21 and exponent notation outside.
 * The JVM's `Double.toString` differs (`1.0`, `1.0E21`, and not always shortest on Android).
 */
fun jsonNumberString(x: Double): String {
    if (x == 0.0) return "0"
    if (x == x.toLong().toDouble() && kotlin.math.abs(x) < 9e15) return x.toLong().toString()
    val negative = x < 0
    val exact = BigDecimal(kotlin.math.abs(x))
    var shortest = exact
    for (precision in 1..17) {
        val candidate = exact.round(MathContext(precision, RoundingMode.HALF_EVEN))
        if (candidate.toDouble() == kotlin.math.abs(x)) {
            shortest = candidate
            break
        }
    }
    val stripped = shortest.stripTrailingZeros()
    val digits = stripped.unscaledValue().toString()
    val k = digits.length
    // value = 0.digits × 10^n
    val n = k - stripped.scale()
    val body = when {
        n in k..21 -> digits + "0".repeat(n - k)
        n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
        n in -5..0 -> "0." + "0".repeat(-n) + digits
        else -> {
            val e = n - 1
            val mantissa = if (k == 1) digits else digits[0] + "." + digits.substring(1)
            mantissa + "e" + (if (e < 0) "-" else "+") + kotlin.math.abs(e)
        }
    }
    return if (negative) "-$body" else body
}
