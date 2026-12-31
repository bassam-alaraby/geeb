package dev.geeb.wallet.update

internal class JsonParseException(message: String) : RuntimeException(message)

/**
 * Minimal strict RFC 8259 JSON parser used by the updater to avoid external networking/JSON SDKs.
 */
internal object SimpleJson {
    private const val MAX_DEPTH = 32

    fun parse(input: String): Any? {
        val parser = Parser(input)
        val value = parser.parseValue(depth = 0)
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw JsonParseException("Unexpected trailing character at index ${parser.pos}")
        }
        return value
    }

    private class Parser(private val src: String) {
        var pos: Int = 0
            private set

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonParseException("JSON nesting depth exceeded")
            skipWhitespace()
            if (isAtEnd()) throw JsonParseException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseException("Unexpected character '${src[pos]}' at index $pos")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (!peek('"')) throw JsonParseException("Expected string key at index $pos")
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw JsonParseException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            expect('[')
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw JsonParseException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw JsonParseException("Unterminated escape")
                        val esc = src[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw JsonParseException("Invalid unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid unicode escape '\\u$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$esc'")
                        }
                    }
                    ch.code < 0x20 -> throw JsonParseException("Unescaped control character in string")
                    else -> sb.append(ch)
                }
            }
            throw JsonParseException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            if (isAtEnd()) throw JsonParseException("Invalid number")
            if (peek('0')) {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw JsonParseException("Invalid number at index $pos")
            }

            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                if (isAtEnd() || src[pos] !in '0'..'9') throw JsonParseException("Invalid fraction")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                if (isAtEnd() || src[pos] !in '0'..'9') throw JsonParseException("Invalid exponent")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: throw JsonParseException("Invalid number '$token'")
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull()
                    ?: throw JsonParseException("Invalid integer '$token'")
            }
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, startIndex = pos)) {
                throw JsonParseException("Expected '$literal' at index $pos")
            }
            pos += literal.length
            return value
        }

        private fun peek(expected: Char): Boolean = pos < src.length && src[pos] == expected

        private fun expect(expected: Char) {
            if (!peek(expected)) throw JsonParseException("Expected '$expected' at index $pos")
            pos++
        }
    }
}
