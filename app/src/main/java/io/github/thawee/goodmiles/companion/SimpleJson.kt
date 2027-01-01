package io.github.thawee.goodmiles.companion

/**
 * Tiny zero-dependency RFC 8259 JSON parser/encoder so Goodmiles Companion's client and
 * backup parsers run identically on Android and pure-JVM unit tests without Robolectric.
 */
object SimpleJson {
    fun parseObject(text: String): Map<String, Any?> {
        val p = Parser(text)
        val v = p.document()
        @Suppress("UNCHECKED_CAST")
        return v as? Map<String, Any?> ?: error("Expected JSON object")
    }

    fun parseArray(text: String): List<Any?> {
        val p = Parser(text)
        val v = p.document()
        @Suppress("UNCHECKED_CAST")
        return v as? List<Any?> ?: error("Expected JSON array")
    }

    fun encode(value: Any?): String =
        when (value) {
            null -> "null"
            is Boolean -> value.toString()
            is Number -> value.toString()
            is String -> quote(value)
            is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) -> "${quote(k.toString())}:${encode(v)}" }
            is Iterable<*> -> value.joinToString(",", "[", "]") { encode(it) }
            else -> quote(value.toString())
        }

    private fun quote(s: String): String =
        buildString(s.length + 2) {
            append('"')
            for (c in s) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
            append('"')
        }

    private class Parser(private val s: String) {
        private var i = 0

        fun document(): Any? = value().also {
            ws()
            require(i == s.length) { "Unexpected data after JSON document" }
        }

        private var depth = 0

        fun value(): Any? {
            require(++depth <= 64) { "JSON nesting limit exceeded" }
            return try {
                parseValue()
            } finally {
                depth--
            }
        }

        private fun parseValue(): Any? {
            ws()
            if (i >= s.length) error("Unexpected end of JSON")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> num()
            }
        }

        private fun obj(): Map<String, Any?> {
            i++
            ws()
            val out = linkedMapOf<String, Any?>()
            if (peek() == '}') {
                i++
                return out
            }
            while (true) {
                ws()
                val key = str()
                ws()
                expect(':')
                out[key] = value()
                ws()
                when (peek()) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return out
                    }
                    else -> error("Expected , or } at $i")
                }
            }
        }

        private fun arr(): List<Any?> {
            i++
            ws()
            val out = mutableListOf<Any?>()
            if (peek() == ']') {
                i++
                return out
            }
            while (true) {
                out.add(value())
                ws()
                when (peek()) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return out
                    }
                    else -> error("Expected , or ] at $i")
                }
            }
        }

        private fun str(): String {
            expect('"')
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val esc = s[i++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(s.substring(i, i + 4).toInt(16).toChar())
                            i += 4
                        }
                        else -> error("Bad escape \\$esc")
                    }
                } else {
                    sb.append(c)
                }
            }
            error("Unterminated string")
        }

        private fun num(): Number {
            val start = i
            if (peek() == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                i++
                if (peek() == '+' || peek() == '-') i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val token = s.substring(start, i)
            return if (isFloat) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!s.startsWith(word, i)) error("Expected $word at $i")
            i += word.length
            return result
        }

        private fun expect(c: Char) {
            if (i >= s.length || s[i] != c) error("Expected $c at $i")
            i++
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun ws() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }
    }
}

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.arr(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()

internal fun Map<String, Any?>.str(key: String): String? = (this[key] as? String)?.takeIf { it.isNotBlank() }

internal fun Map<String, Any?>.intVal(key: String): Int? = (this[key] as? Number)?.toInt()

internal fun Map<String, Any?>.longVal(key: String): Long? = (this[key] as? Number)?.toLong()

internal fun Map<String, Any?>.doubleVal(key: String): Double? = (this[key] as? Number)?.toDouble()?.takeIf { it.isFinite() }

internal fun Map<String, Any?>.boolVal(key: String, default: Boolean = false): Boolean = this[key] as? Boolean ?: default
