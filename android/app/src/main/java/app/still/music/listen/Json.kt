package app.still.music.listen

import java.io.Reader

/**
 * A small pull reader for JSON, enough for tokenizer.json (32 MB for
 * EmbeddingGemma 2): read once front to back, nothing kept but what the
 * caller keeps. Plain Kotlin, so it runs the same on the phone and in tests.
 */
internal class JsonPull(reader: Reader) {
    private val r = if (reader is java.io.BufferedReader) reader else reader.buffered(1 shl 16)
    private var peeked = -2

    private fun read(): Int { if (peeked != -2) { val c = peeked; peeked = -2; return c }; return r.read() }
    private fun peekChar(): Int { if (peeked == -2) peeked = r.read(); return peeked }
    private fun skipSpace() { while (true) { val c = peekChar(); if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == ','.code || c == ':'.code) read() else return } }

    /** The next value's first character: '{', '[', '"', 'n', 't', 'f', a digit or '-'; '}' or ']' at the end of one. */
    fun peek(): Char { skipSpace(); val c = peekChar(); if (c < 0) throw IllegalStateException("end of json"); return c.toChar() }

    fun beginObject() = expect('{')
    fun endObject() = expect('}')
    fun beginArray() = expect('[')
    fun endArray() = expect(']')
    fun hasNext(): Boolean { val c = peek(); return c != '}' && c != ']' }
    private fun expect(ch: Char) { val c = peek(); if (c != ch) throw IllegalStateException("expected $ch, got $c"); read() }

    fun nextName(): String = nextString()

    fun nextString(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            val c = read()
            when {
                c < 0 -> throw IllegalStateException("end of json in a string")
                c == '"'.code -> return sb.toString()
                c == '\\'.code -> when (val e = read().toChar()) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                    'u' -> { var v = 0; repeat(4) { v = v * 16 + Character.digit(read(), 16) }; sb.append(v.toChar()) }
                    else -> sb.append(e)
                }
                else -> sb.append(c.toChar())
            }
        }
    }

    private fun literal(): String {
        skipSpace()
        val sb = StringBuilder()
        while (true) {
            val c = peekChar()
            if (c < 0 || c == ','.code || c == '}'.code || c == ']'.code || c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) return sb.toString()
            sb.append(read().toChar())
        }
    }

    fun nextInt(): Int = literal().toDouble().toInt()
    fun nextDouble(): Double = literal().toDouble()
    fun nextBoolean(): Boolean = literal() == "true"
    /** null, a string, a number, true or false, as the plain value. */
    fun nextScalar(): Any? = when (peek()) { '"' -> nextString(); else -> literal().let { if (it == "null") null else if (it == "true") true else if (it == "false") false else it.toDouble() } }

    fun skipValue() {
        when (peek()) {
            '{' -> { beginObject(); while (hasNext()) { nextName(); skipValue() }; endObject() }
            '[' -> { beginArray(); while (hasNext()) skipValue(); endArray() }
            '"' -> nextString()
            else -> literal()
        }
    }

    /** Small values whole: objects as maps, arrays as lists. */
    fun nextValue(): Any? = when (peek()) {
        '{' -> { beginObject(); val m = LinkedHashMap<String, Any?>(); while (hasNext()) { val k = nextName(); m[k] = nextValue() }; endObject(); m }
        '[' -> { beginArray(); val l = ArrayList<Any?>(); while (hasNext()) l += nextValue(); endArray(); l }
        else -> nextScalar()
    }
}
