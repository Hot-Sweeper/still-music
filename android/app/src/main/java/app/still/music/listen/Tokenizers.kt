package app.still.music.listen

import java.io.File
import java.io.InputStreamReader

/**
 * The two tokenizers, ported from @huggingface/tokenizers 0.2 (what
 * transformers.js 4.3 on the desktop uses) for the exact tokenizer.json files
 * the desktop has: words become the same ids on the phone, so the same
 * vectors. Read straight from tokenizer.json; nothing else is needed.
 *  - CLAP (larger_clap_music_and_speech): RoBERTa, byte level BPE.
 *  - EmbeddingGemma 2: Gemma's BPE with "▁" for spaces and byte fallback.
 */
internal class Tokens(val ids: Array<LongArray>, val mask: Array<LongArray>) {
    val rows get() = ids.size
    val cols get() = ids.firstOrNull()?.size ?: 0
}

/** token id pair -> merge rank, open addressing on longs: 514 906 merges in about 12 MB. */
internal class PairRanks(capacity: Int) {
    private var size = Integer.highestOneBit(maxOf(16, capacity * 2 - 1)) shl 1
    private val keys = LongArray(size) { EMPTY }
    private val values = IntArray(size)
    private val mask = size - 1

    private fun slot(k: Long): Int { var h = k * -0x61c8864680b583ebL; h = h xor (h ushr 29); return (h.toInt()) and mask }
    fun put(a: Int, b: Int, rank: Int) {
        val k = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
        var i = slot(k)
        while (keys[i] != EMPTY && keys[i] != k) i = (i + 1) and mask
        keys[i] = k; values[i] = rank
    }
    fun has(a: Int, b: Int): Boolean = get(a, b) >= 0
    fun get(a: Int, b: Int): Int {
        val k = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
        var i = slot(k)
        while (true) {
            val x = keys[i]
            if (x == EMPTY) return -1
            if (x == k) return values[i]
            i = (i + 1) and mask
        }
    }
    private companion object { const val EMPTY = Long.MIN_VALUE }
}

internal class AddedToken(val content: String, val id: Int, val lstrip: Boolean, val rstrip: Boolean)

/** vocab, merges and added tokens of a tokenizer.json, the rest checked against what the port expects. */
internal class TokenizerFile(val vocab: HashMap<String, Int>, val ranks: PairRanks, val added: List<AddedToken>, val modelType: String) {
    companion object {
        fun read(file: File): TokenizerFile = InputStreamReader(file.inputStream(), Charsets.UTF_8).use { read(it) }

        fun read(reader: java.io.Reader): TokenizerFile {
            val p = JsonPull(reader)
            var vocab = HashMap<String, Int>()
            val merges = ArrayList<Pair<String, String>>()
            val added = ArrayList<AddedToken>()
            var type = ""
            p.beginObject()
            while (p.hasNext()) {
                when (p.nextName()) {
                    "added_tokens" -> {
                        p.beginArray()
                        while (p.hasNext()) {
                            @Suppress("UNCHECKED_CAST") val o = p.nextValue() as Map<String, Any?>
                            added += AddedToken(o["content"] as String, (o["id"] as Double).toInt(), o["lstrip"] == true, o["rstrip"] == true)
                        }
                        p.endArray()
                    }
                    "model" -> {
                        p.beginObject()
                        while (p.hasNext()) {
                            when (p.nextName()) {
                                "type" -> type = p.nextString()
                                "vocab" -> {
                                    vocab = HashMap(300_000)
                                    p.beginObject(); while (p.hasNext()) { val k = p.nextName(); vocab[k] = p.nextInt() }; p.endObject()
                                }
                                "merges" -> {
                                    merges.ensureCapacity(520_000)
                                    p.beginArray()
                                    while (p.hasNext()) {
                                        if (p.peek() == '[') { p.beginArray(); val a = p.nextString(); val b = p.nextString(); while (p.hasNext()) p.skipValue(); p.endArray(); merges += a to b }
                                        else {
                                            // "a b": JS split(" ", 2), so a third part would be dropped.
                                            val s = p.nextString().split(' ')
                                            merges += s[0] to (s.getOrNull(1) ?: "")
                                        }
                                    }
                                    p.endArray()
                                }
                                else -> p.skipValue()
                            }
                        }
                        p.endObject()
                    }
                    else -> p.skipValue()
                }
            }
            p.endObject()
            val ranks = PairRanks(merges.size)
            // A later duplicate of a pair replaces the earlier one (JS: new Map(entries)); go back to front and keep the first seen from the back.
            val seen = HashSet<Long>()
            for (i in merges.indices.reversed()) {
                val (a, b) = merges[i]
                val ia = vocab[a] ?: continue
                val ib = vocab[b] ?: continue
                if (seen.add((ia.toLong() shl 32) or (ib.toLong() and 0xffffffffL))) ranks.put(ia, ib, i)
            }
            return TokenizerFile(vocab, ranks, added, type)
        }
    }
}

/** BPE.ts: the lowest ranked pair merges first, the leftmost of equal ones. */
internal class Bpe(private val f: TokenizerFile) {
    private val cache = object : LinkedHashMap<String, List<String>>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<String>>) = size > 10_000
    }

    fun bpe(token: String): List<String> {
        if (token.isEmpty()) return emptyList()
        cache[token]?.let { return it }
        val syms = ArrayList<String>()
        var i = 0
        while (i < token.length) { val cp = token.codePointAt(i); val n = Character.charCount(cp); syms += token.substring(i, i + n); i += n }
        val ids = IntArray(syms.size) { f.vocab[syms[it]] ?: -1 }.toMutableList()
        while (syms.size > 1) {
            var best = -1; var bestRank = Int.MAX_VALUE
            for (j in 0 until syms.size - 1) {
                if (ids[j] < 0 || ids[j + 1] < 0) continue
                val r = f.ranks.get(ids[j], ids[j + 1])
                if (r in 0 until bestRank) { bestRank = r; best = j }
            }
            if (best < 0) break
            val merged = syms[best] + syms[best + 1]
            syms[best] = merged; ids[best] = f.vocab[merged] ?: -1
            syms.removeAt(best + 1); ids.removeAt(best + 1)
        }
        if (token.length < 256) cache[token] = syms
        return syms
    }
}

/** Text around added tokens (DictionarySplitter): the longest added token at each place is cut out whole. */
internal fun splitAdded(text: String, added: Map<String, AddedToken>): List<String> {
    if (added.isEmpty()) return listOf(text)
    val firsts = added.keys.map { it[0] }.toSet()
    val out = ArrayList<String>()
    var start = 0; var i = 0
    while (i < text.length) {
        var match: String? = null
        if (text[i] in firsts) for (k in added.keys) if (text.startsWith(k, i) && (match == null || k.length > match.length)) match = k
        if (match != null) {
            if (i > start) out += text.substring(start, i)
            out += match
            i += match.length; start = i
        } else i++
    }
    if (start < text.length) out += text.substring(start)
    // lstrip / rstrip of added tokens trim the text beside them.
    for (j in out.indices) added[out[j]]?.let { t ->
        if (t.lstrip && j > 0) out[j - 1] = out[j - 1].trimEnd()
        if (t.rstrip && j < out.size - 1) out[j + 1] = out[j + 1].trimStart()
    }
    return out
}

/** Pads rows to the longest one on the right (padding: true). */
internal fun pad(rows: List<IntArray>, padId: Int): Tokens {
    val n = rows.maxOf { it.size }
    return Tokens(
        Array(rows.size) { r -> LongArray(n) { if (it < rows[r].size) rows[r][it].toLong() else padId.toLong() } },
        Array(rows.size) { r -> LongArray(n) { if (it < rows[r].size) 1L else 0L } },
    )
}

/** CLAP's text side: RoBERTa (ByteLevel pre-tokenizer, BPE, <s> A </s>, pad 1, at most 512). */
internal class ClapTokenizer(private val f: TokenizerFile) {
    private val bpe = Bpe(f)
    private val added = f.added.associateBy { it.content }
    // ByteLevel's split, JS /u semantics: Unicode letters, numbers and white space.
    private val javaPattern = java.util.regex.Pattern.compile(
        "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+", java.util.regex.Pattern.UNICODE_CHARACTER_CLASS)
    private val bos = f.vocab.getValue("<s>"); private val eos = f.vocab.getValue("</s>"); private val padId = f.vocab.getValue("<pad>")

    init { require(f.modelType == "BPE") { "CLAP tokenizer: expected BPE, got ${f.modelType}" } }

    fun ids(text: String): IntArray {
        val out = ArrayList<Int>()
        out += bos
        for (section in splitAdded(text, added)) {
            if (section.isEmpty()) continue
            added[section]?.let { out += it.id; continue }
            for (m in javaPattern.matcher(section).let { mt -> generateSequence { if (mt.find()) mt.group() else null }.toList() }) {
                val piece = buildString { for (b in m.toByteArray(Charsets.UTF_8)) append(BYTES[b.toInt() and 0xff]) }
                for (t in bpe.bpe(piece)) f.vocab[t]?.let { out += it }
            }
        }
        // truncation: true at model_max_length 512, the end token kept.
        if (out.size > 511) { while (out.size > 511) out.removeAt(out.size - 1) }
        out += eos
        return out.toIntArray()
    }

    fun encode(texts: List<String>): Tokens = pad(texts.map(::ids), padId)

    companion object {
        /** GPT-2's bytes_to_unicode: every byte a printable character. */
        val BYTES: CharArray = CharArray(256).also { t ->
            val keep = (('!'.code..'~'.code) + ('¡'.code..'¬'.code) + ('®'.code..'ÿ'.code)).toSet()
            var n = 0
            for (b in 0 until 256) t[b] = if (b in keep) b.toChar() else (256 + n++).toChar()
        }
    }
}

/** EmbeddingGemma 2's text side: " " to "▁", one BPE word, byte fallback, <bos> A <eos>, pad 0. */
internal class GemmaTokenizer(private val f: TokenizerFile) {
    private val bpe = Bpe(f)
    private val added = f.added.associateBy { it.content }
    val bos = f.vocab.getValue("<bos>"); val eos = f.vocab.getValue("<eos>"); val padId = f.vocab.getValue("<pad>")
    private val unk = f.vocab["<unk>"]

    init { require(f.modelType == "BPE") { "Gemma tokenizer: expected BPE, got ${f.modelType}" } }

    fun id(token: String): Int = added[token]?.id ?: f.vocab.getValue(token)

    fun ids(text: String): IntArray {
        val out = ArrayList<Int>()
        out += bos
        for (section in splitAdded(text, added)) {
            if (section.isEmpty()) continue
            added[section]?.let { out += it.id; continue }
            val normal = section.replace(" ", "▁")
            if (normal.isEmpty()) continue
            val before = out.size
            for (t in bpe.bpe(normal)) {
                val id = f.vocab[t]
                if (id != null) { out += id; continue }
                val bytes = t.toByteArray(Charsets.UTF_8).map { f.vocab["<0x%02X".format(it.toInt() and 0xff) + ">"] }
                if (bytes.all { it != null }) bytes.forEach { out += it!! } else if (unk != null) out += unk
            }
            // fuse_unk: neighbouring unknowns are one.
            if (unk != null) { var j = before + 1; while (j < out.size) { if (out[j] == unk && out[j - 1] == unk) out.removeAt(j) else j++ } }
        }
        out += eos
        return out.toIntArray()
    }

    fun encode(texts: List<String>): Tokens = pad(texts.map(::ids), padId)
}
