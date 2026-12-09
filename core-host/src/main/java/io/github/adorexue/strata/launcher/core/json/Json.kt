package io.github.adorexue.strata.launcher.core.json

/**
 * Minimal JSON reader, on purpose.
 *
 * The launcher has to read Minecraft version manifests, and pulling a JSON library into the host
 * layer for that one job is not worth the dependency. This parser covers the JSON subset that
 * manifests actually use (objects, arrays, strings with escapes, numbers, booleans, null) and
 * throws [JsonException] on anything malformed.
 */
sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue

    data class Arr(val items: List<JsonValue>) : JsonValue

    data class Str(val value: String) : JsonValue

    data class Num(val value: Double) : JsonValue

    data class Bool(val value: Boolean) : JsonValue

    data object Null : JsonValue
}

class JsonException(message: String) : IllegalArgumentException(message)

fun JsonValue?.asString(): String? = (this as? JsonValue.Str)?.value

fun JsonValue?.asInt(): Int? = (this as? JsonValue.Num)?.value?.toInt()

fun JsonValue?.asObject(): Map<String, JsonValue>? = (this as? JsonValue.Obj)?.fields

fun JsonValue?.asArray(): List<JsonValue>? = (this as? JsonValue.Arr)?.items

/** Null safe field access: missing keys and non objects both read as null. */
operator fun JsonValue?.get(key: String): JsonValue? = asObject()?.get(key)

object Json {

    /** Parses [text]; returns null instead of throwing when the document is malformed. */
    fun parseOrNull(text: String): JsonValue? = try {
        parse(text)
    } catch (error: JsonException) {
        null
    }

    fun parse(text: String): JsonValue {
        val reader = Reader(text)
        val value = reader.readValue()
        reader.skipWhitespace()
        if (!reader.atEnd()) throw JsonException("trailing content at offset " + reader.offset)
        return value
    }

    private class Reader(private val text: String) {
        var offset: Int = 0
            private set

        fun atEnd(): Boolean = offset >= text.length

        fun skipWhitespace() {
            while (offset < text.length && text[offset].isWhitespace()) offset++
        }

        fun readValue(): JsonValue {
            skipWhitespace()
            if (atEnd()) throw JsonException("unexpected end of input")
            return when (val ch = text[offset]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JsonValue.Str(readString())
                't' -> readLiteral("true", JsonValue.Bool(true))
                'f' -> readLiteral("false", JsonValue.Bool(false))
                'n' -> readLiteral("null", JsonValue.Null)
                else -> if (ch == '-' || ch.isDigit()) readNumber() else {
                    throw JsonException("unexpected character '" + ch + "' at offset " + offset)
                }
            }
        }

        private fun readObject(): JsonValue.Obj {
            expect('{')
            val fields = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (peek() == '}') {
                offset++
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                fields[key] = readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> offset++
                    '}' -> {
                        offset++
                        return JsonValue.Obj(fields)
                    }

                    else -> throw JsonException("expected ',' or '}' at offset " + offset)
                }
            }
        }

        private fun readArray(): JsonValue.Arr {
            expect('[')
            val items = ArrayList<JsonValue>()
            skipWhitespace()
            if (peek() == ']') {
                offset++
                return JsonValue.Arr(items)
            }
            while (true) {
                items.add(readValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> offset++
                    ']' -> {
                        offset++
                        return JsonValue.Arr(items)
                    }

                    else -> throw JsonException("expected ',' or ']' at offset " + offset)
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val builder = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonException("unterminated string")
                when (val ch = text[offset++]) {
                    '"' -> return builder.toString()
                    '\\' -> builder.append(readEscape())
                    else -> builder.append(ch)
                }
            }
        }

        private fun readEscape(): Char {
            if (atEnd()) throw JsonException("unterminated escape")
            return when (val ch = text[offset++]) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (offset + 4 > text.length) throw JsonException("truncated unicode escape")
                    val hex = text.substring(offset, offset + 4)
                    offset += 4
                    hex.toIntOrNull(16)?.toChar() ?: throw JsonException("bad unicode escape " + hex)
                }

                else -> throw JsonException("bad escape '\\" + ch + "'")
            }
        }

        private fun readNumber(): JsonValue.Num {
            val start = offset
            if (peek() == '-') offset++
            while (!atEnd() && (text[offset].isDigit() || text[offset] in ".eE+-")) offset++
            val raw = text.substring(start, offset)
            val value = raw.toDoubleOrNull() ?: throw JsonException("bad number '" + raw + "'")
            return JsonValue.Num(value)
        }

        private fun readLiteral(literal: String, value: JsonValue): JsonValue {
            if (!text.startsWith(literal, offset)) {
                throw JsonException("expected '" + literal + "' at offset " + offset)
            }
            offset += literal.length
            return value
        }

        private fun expect(expected: Char) {
            skipWhitespace()
            if (atEnd() || text[offset] != expected) {
                throw JsonException("expected '" + expected + "' at offset " + offset)
            }
            offset++
        }

        private fun peek(): Char = if (atEnd()) '\u0000' else text[offset]
    }
}
