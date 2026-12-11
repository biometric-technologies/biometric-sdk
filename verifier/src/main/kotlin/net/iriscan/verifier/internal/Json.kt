package net.iriscan.verifier.internal

/**
 * A minimal JSON (RFC 8259) reader for Play Integrity verdicts: objects become maps, arrays lists, numbers
 * [java.math.BigDecimal], and true, false and null [Boolean] or null. Rejects trailing data and nesting deeper than
 * 32 levels.
 */
internal object Json {
    class Error(message: String) : Exception(message)

    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.pos != text.length) throw Error("data after the JSON value")
        return v
    }

    private class Parser(val s: String) {
        var pos = 0

        fun ws() {
            while (pos < s.length && s[pos] in " \t\r\n") pos++
        }

        fun expect(c: Char) {
            if (pos >= s.length || s[pos] != c) throw Error("expected '$c' at $pos")
            pos++
        }

        fun value(depth: Int): Any? {
            if (depth > 32) throw Error("JSON nested too deep")
            if (pos >= s.length) throw Error("JSON ends early")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw Error("unexpected '$c' at $pos")
            }
        }

        fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) throw Error("unexpected token at $pos")
            pos += word.length
            return v
        }

        fun obj(depth: Int): Map<String, Any?> {
            expect('{')
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return m
            }
            while (true) {
                ws()
                val k = str()
                ws()
                expect(':')
                ws()
                if (m.containsKey(k)) throw Error("duplicate key '$k'")
                m[k] = value(depth + 1)
                ws()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                expect('}')
                return m
            }
        }

        fun arr(depth: Int): List<Any?> {
            expect('[')
            val l = ArrayList<Any?>()
            ws()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return l
            }
            while (true) {
                ws()
                l += value(depth + 1)
                ws()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                expect(']')
                return l
            }
        }

        fun str(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (pos >= s.length) throw Error("unterminated string")
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= s.length) throw Error("unterminated escape")
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw Error("short \\u escape")
                                sb.append(s.substring(pos, pos + 4).toIntOrNull(16)?.toChar() ?: throw Error("bad \\u escape"))
                                pos += 4
                            }
                            else -> throw Error("bad escape \\$e")
                        }
                    }
                    c < ' ' -> throw Error("control character in string")
                    else -> sb.append(c)
                }
            }
        }

        fun num(): java.math.BigDecimal {
            val m = NUMBER.find(s, pos)?.takeIf { it.range.first == pos } ?: throw Error("bad number at $pos")
            pos += m.value.length
            return java.math.BigDecimal(m.value)
        }
    }
}
