package io.imagekit.videoanalytics.core

/** Minimal JSON reader for tests: objects keep key order, numbers are `Double`, `null` is Kotlin null. */
internal fun parseJson(text: String): Any? {
    val reader = JsonReader(text)
    val value = reader.readValue()
    reader.skipWhitespace()
    require(reader.atEnd()) { "trailing characters at ${reader.pos}" }
    return value
}

private class JsonReader(private val s: String) {
    var pos = 0

    fun atEnd() = pos >= s.length

    fun skipWhitespace() {
        while (pos < s.length && s[pos] in " \t\n\r") pos++
    }

    fun readValue(): Any? {
        skipWhitespace()
        require(pos < s.length) { "unexpected end" }
        return when (val c = s[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> if (c == '-' || c in '0'..'9') readNumber() else error("unexpected '$c' at $pos")
        }
    }

    private fun literal(word: String, value: Any?): Any? {
        require(s.startsWith(word, pos)) { "bad literal at $pos" }
        pos += word.length
        return value
    }

    private fun readObject(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        pos++
        skipWhitespace()
        if (s[pos] == '}') return out.also { pos++ }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            require(s[pos] == ':') { "expected ':' at $pos" }
            pos++
            out[key] = readValue()
            skipWhitespace()
            when (s[pos++]) {
                ',' -> continue
                '}' -> return out
                else -> error("expected ',' or '}' at ${pos - 1}")
            }
        }
    }

    private fun readArray(): List<Any?> {
        val out = ArrayList<Any?>()
        pos++
        skipWhitespace()
        if (s[pos] == ']') return out.also { pos++ }
        while (true) {
            out.add(readValue())
            skipWhitespace()
            when (s[pos++]) {
                ',' -> continue
                ']' -> return out
                else -> error("expected ',' or ']' at ${pos - 1}")
            }
        }
    }

    private fun readString(): String {
        require(s[pos] == '"') { "expected string at $pos" }
        pos++
        val sb = StringBuilder()
        while (true) {
            val c = s[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> when (val e = s[pos++]) {
                    '"', '\\', '/' -> sb.append(e)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                        pos += 4
                    }
                    else -> error("bad escape at ${pos - 1}")
                }
                else -> sb.append(c)
            }
        }
    }

    private fun readNumber(): Double {
        val start = pos
        while (pos < s.length && (s[pos] in '0'..'9' || s[pos] in "+-.eE")) pos++
        return s.substring(start, pos).toDouble()
    }
}
