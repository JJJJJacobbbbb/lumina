package com.genui.learn.feature.chat

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Inflater

/**
 * Dependency-free PDF text extractor for chat attachments.
 *
 * Handles uncompressed and FlateDecode content streams, the common text-showing operators
 * (Tj / TJ / ' / "), and ToUnicode CMaps so CJK documents using Identity-H CID fonts decode
 * into real characters instead of binary noise. Returns null when nothing readable can be
 * recovered, so callers can explain the limitation rather than dumping garbage into the chat.
 */
internal object PdfTextExtractor {
    private const val MAX_INFLATED_BYTES = 12 * 1024 * 1024
    private const val MAX_TOTAL_STREAM_BYTES = 32 * 1024 * 1024
    private const val MAX_OUTPUT_CHARS = 24_000
    private const val DICT_LOOKBACK = 800
    private const val IMAGE_LOOKBACK = 160
    private const val MIN_PLAIN_TEXT_CHARS = 24

    private val latin1: Charset = Charsets.ISO_8859_1
    private val winAnsi: Charset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

    private val codeSpaceRegex = Regex("""begincodespacerange\s*<([0-9A-Fa-f]+)>""")
    private val bfCharSectionRegex = Regex("""beginbfchar([\s\S]*?)endbfchar""")
    private val bfRangeSectionRegex = Regex("""beginbfrange([\s\S]*?)endbfrange""")
    private val pairRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val tripleRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val arrayRangeRegex = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[([^\]]*)\]""")
    private val arrayItemRegex = Regex("""<([0-9A-Fa-f]+)>""")

    private class CMap(val codeBytes: Int, val map: Map<Int, String>)

    fun isPdf(bytes: ByteArray): Boolean {
        if (bytes.size < 5) return false
        val probe = String(bytes, 0, minOf(bytes.size, 1024), latin1)
        return probe.contains("%PDF-")
    }

    fun extract(bytes: ByteArray, maxChars: Int = MAX_OUTPUT_CHARS): String? {
        if (!isPdf(bytes)) return null
        val streams = decodeStreams(bytes)
        if (streams.isEmpty()) return null

        val singleByteMap = LinkedHashMap<Int, String>()
        val doubleByteMap = LinkedHashMap<Int, String>()
        for (stream in streams) {
            if (!stream.contains("begincmap")) continue
            val cmap = parseCMap(stream) ?: continue
            val target = if (cmap.codeBytes >= 2) doubleByteMap else singleByteMap
            for ((code, value) in cmap.map) {
                if (!target.containsKey(code)) target[code] = value
            }
        }
        val single = if (singleByteMap.isEmpty()) null else singleByteMap
        val double = if (doubleByteMap.isEmpty()) null else doubleByteMap

        val out = StringBuilder()
        var trustDecoded = false
        for (stream in streams) {
            if (out.length >= maxChars) break
            if (!stream.contains("BT")) continue
            if (!stream.contains("Tj") && !stream.contains("TJ")) continue
            if (extractContent(stream, out, maxChars, single, double)) trustDecoded = true
        }
        return normalize(out, maxChars, trustDecoded)
    }

    /** Collects every non-image stream payload, inflating FlateDecode ones on the way. */
    private fun decodeStreams(bytes: ByteArray): List<String> {
        val source = String(bytes, latin1)
        val streams = ArrayList<String>()
        var total = 0
        var cursor = 0
        while (true) {
            val streamIdx = source.indexOf("stream", cursor)
            if (streamIdx < 0) break
            var dataStart = streamIdx + 6
            if (dataStart < source.length && source[dataStart] == '\r') dataStart++
            if (dataStart < source.length && source[dataStart] == '\n') dataStart++
            val endIdx = source.indexOf("endstream", dataStart)
            if (endIdx <= dataStart) break
            cursor = endIdx + 9

            val dictStart = (streamIdx - DICT_LOOKBACK).coerceAtLeast(0)
            val dict = source.substring(dictStart, streamIdx)
            val dictTail = dict.substring(maxOf(0, dict.length - IMAGE_LOOKBACK))
            if (dictTail.contains("/Image")) continue

            val raw = source.substring(dataStart, endIdx).toByteArray(latin1)
            val payload: ByteArray? = if (dict.contains("FlateDecode")) inflate(raw) else raw
            if (payload == null || payload.isEmpty()) continue
            total += payload.size
            if (total > MAX_TOTAL_STREAM_BYTES) break
            streams.add(String(payload, latin1))
        }
        return streams
    }

    private fun inflate(data: ByteArray): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size.coerceAtLeast(512))
            val buffer = ByteArray(8192)
            var total = 0
            while (!inflater.finished() && total < MAX_INFLATED_BYTES) {
                val read = inflater.inflate(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
            if (total == 0) null else out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { inflater.end() }
        }
    }

    private class Operand(val bytes: ByteArray?, val number: Double?)

    /**
     * Walks one content stream and appends the text shown by Tj/TJ/'/".
     * Returns true when at least one byte sequence was resolved through a ToUnicode map,
     * which tells [normalize] the output is real text rather than raw byte noise.
     */
    private fun extractContent(
        content: String,
        out: StringBuilder,
        maxChars: Int,
        singleByteMap: Map<Int, String>?,
        doubleByteMap: Map<Int, String>?,
    ): Boolean {
        var i = 0
        val n = content.length
        val operands = ArrayList<Operand>(16)
        var pendingBreak = false
        var trustDecoded = false

        fun emit(text: String, mapped: Boolean) {
            if (mapped) trustDecoded = true
            if (text.isEmpty()) return
            if (pendingBreak) {
                appendBreak(out)
                pendingBreak = false
            }
            out.append(text)
        }

        while (i < n && out.length < maxChars) {
            val c = content[i]
            when {
                c == '(' -> {
                    val parsed = readLiteralString(content, i)
                    if (parsed == null) {
                        i++
                    } else {
                        operands.add(Operand(parsed.first, null))
                        i = parsed.second
                    }
                }
                c == '<' && i + 1 < n && content[i + 1] == '<' -> i += 2
                c == '<' -> {
                    val parsed = readHexString(content, i)
                    if (parsed == null) {
                        i++
                    } else {
                        operands.add(Operand(parsed.first, null))
                        i = parsed.second
                    }
                }
                c == '/' -> {
                    i++
                    while (i < n && !isTokenDelimiter(content[i])) i++
                }
                c == '%' -> {
                    while (i < n && content[i] != '\n' && content[i] != '\r') i++
                }
                c == '[' || c == ']' || c == '{' || c == '}' -> i++
                c.isWhitespace() -> i++
                else -> {
                    val start = i
                    while (i < n && !content[i].isWhitespace() && !isTokenDelimiter(content[i])) i++
                    if (i == start) {
                        i++
                        continue
                    }
                    val token = content.substring(start, i)
                    when (token) {
                        "Tj", "'", "\"" -> {
                            val decoded = joinText(operands, useKerning = false, singleByteMap, doubleByteMap)
                            operands.clear()
                            emit(decoded.first, decoded.second)
                            if (token != "Tj") pendingBreak = true
                        }
                        "TJ" -> {
                            val decoded = joinText(operands, useKerning = true, singleByteMap, doubleByteMap)
                            operands.clear()
                            emit(decoded.first, decoded.second)
                        }
                        "T*", "Td", "TD", "Tm" -> {
                            operands.clear()
                            if (out.isNotEmpty()) pendingBreak = true
                        }
                        "BT", "ET" -> operands.clear()
                        else -> token.toDoubleOrNull()?.let { operands.add(Operand(null, it)) }
                    }
                }
            }
        }
        return trustDecoded
    }

    private fun isTokenDelimiter(c: Char): Boolean =
        c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' ||
            c == '{' || c == '}' || c == '/' || c == '%'

    private fun appendBreak(out: StringBuilder) {
        if (out.isEmpty()) return
        if (out.last() != '\n') out.append('\n')
    }

    private fun joinText(
        operands: List<Operand>,
        useKerning: Boolean,
        singleByteMap: Map<Int, String>?,
        doubleByteMap: Map<Int, String>?,
    ): Pair<String, Boolean> {
        if (operands.isEmpty()) return "" to false
        val sb = StringBuilder()
        var mapped = false
        for (op in operands) {
            val bytes = op.bytes
            if (bytes != null) {
                val decoded = decodeString(bytes, singleByteMap, doubleByteMap)
                if (decoded.second) mapped = true
                sb.append(decoded.first)
            } else if (useKerning) {
                val shift = op.number ?: 0.0
                if (shift <= -150.0 && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            }
        }
        return sb.toString() to mapped
    }

    private fun decodeString(
        bytes: ByteArray,
        singleByteMap: Map<Int, String>?,
        doubleByteMap: Map<Int, String>?,
    ): Pair<String, Boolean> {
        if (bytes.isEmpty()) return "" to false
        if (doubleByteMap != null && bytes.size >= 2 && bytes.size % 2 == 0) {
            val twoByte = decodeTwoByte(bytes, doubleByteMap)
            if (twoByte != null) return twoByte to true
        }
        if (singleByteMap != null) {
            val oneByte = decodeOneByte(bytes, singleByteMap)
            if (oneByte != null) return oneByte to true
        }
        return String(bytes, winAnsi) to false
    }

    private fun decodeTwoByte(bytes: ByteArray, map: Map<Int, String>): String? {
        val total = bytes.size / 2
        if (total == 0) return null
        val sb = StringBuilder(total)
        var mapped = 0
        var i = 0
        while (i + 1 < bytes.size) {
            val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            val value = map[code]
            if (value != null) {
                sb.append(value)
                mapped++
            }
            i += 2
        }
        if (mapped == 0 || mapped * 2 < total) return null
        return sb.toString()
    }

    private fun decodeOneByte(bytes: ByteArray, map: Map<Int, String>): String? {
        val sb = StringBuilder(bytes.size)
        var mapped = 0
        for (b in bytes) {
            val value = map[b.toInt() and 0xFF]
            if (value != null) {
                sb.append(value)
                mapped++
            } else {
                sb.append(String(byteArrayOf(b), winAnsi))
            }
        }
        if (mapped == 0 || mapped * 2 < bytes.size) return null
        return sb.toString()
    }

    private fun readLiteralString(s: String, start: Int): Pair<ByteArray, Int>? {
        if (start >= s.length || s[start] != '(') return null
        val bytes = ByteArrayOutputStream()
        var depth = 1
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> {
                    if (i + 1 >= s.length) {
                        i++
                        break
                    }
                    val esc = s[i + 1]
                    var consumed = 2
                    when (esc) {
                        'n' -> bytes.write('\n'.code)
                        'r' -> bytes.write('\r'.code)
                        't' -> bytes.write('\t'.code)
                        'b' -> bytes.write('\b'.code)
                        'f' -> bytes.write(12)
                        '(', ')', '\\' -> bytes.write(esc.code)
                        '\r' -> if (i + 2 < s.length && s[i + 2] == '\n') consumed = 3
                        '\n' -> Unit
                        in '0'..'7' -> {
                            var value = esc - '0'
                            var extra = 0
                            while (extra < 2 && i + 2 + extra < s.length && s[i + 2 + extra] in '0'..'7') {
                                value = value * 8 + (s[i + 2 + extra] - '0')
                                extra++
                            }
                            consumed = 2 + extra
                            bytes.write(value and 0xFF)
                        }
                        else -> bytes.write(esc.code)
                    }
                    i += consumed
                }
                c == '(' -> {
                    depth++
                    bytes.write(c.code)
                    i++
                }
                c == ')' -> {
                    depth--
                    i++
                    if (depth == 0) return bytes.toByteArray() to i
                    bytes.write(c.code)
                }
                else -> {
                    bytes.write(c.code)
                    i++
                }
            }
        }
        return bytes.toByteArray() to i
    }

    private fun readHexString(s: String, start: Int): Pair<ByteArray, Int>? {
        if (start >= s.length || s[start] != '<') return null
        val hex = StringBuilder()
        var i = start + 1
        while (i < s.length && s[i] != '>') {
            hex.append(s[i])
            i++
        }
        val end = if (i < s.length) i + 1 else i
        return (hexToBytes(hex.toString()) ?: return null) to end
    }

    private fun parseCMap(text: String): CMap? {
        val map = LinkedHashMap<Int, String>()
        for (section in bfCharSectionRegex.findAll(text)) {
            for (m in pairRegex.findAll(section.groupValues[1])) {
                val code = hexToInt(m.groupValues[1]) ?: continue
                val value = decodeUtf16(m.groupValues[2]) ?: continue
                if (value.isNotEmpty()) map[code] = value
            }
        }
        for (section in bfRangeSectionRegex.findAll(text)) {
            val body = section.groupValues[1]
            for (m in arrayRangeRegex.findAll(body)) {
                val lo = hexToInt(m.groupValues[1]) ?: continue
                val hi = hexToInt(m.groupValues[2]) ?: continue
                var code = lo
                for (item in arrayItemRegex.findAll(m.groupValues[3])) {
                    if (code > hi) break
                    val value = decodeUtf16(item.groupValues[1]) ?: continue
                    if (value.isNotEmpty()) map[code] = value
                    code++
                }
            }
            for (m in tripleRegex.findAll(body)) {
                val lo = hexToInt(m.groupValues[1]) ?: continue
                val hi = hexToInt(m.groupValues[2]) ?: continue
                if (hi < lo) continue
                val base = decodeUtf16(m.groupValues[3]) ?: continue
                if (base.isEmpty()) continue
                val first = base[0].code
                var code = lo
                var offset = 0
                while (code <= hi) {
                    val shifted = first + offset
                    if (shifted > 0xFFFF) break
                    val chars = base.toCharArray()
                    chars[0] = shifted.toChar()
                    map[code] = String(chars)
                    code++
                    offset++
                }
            }
        }
        if (map.isEmpty()) return null
        val spaceWidth = codeSpaceRegex.find(text)?.groupValues?.getOrNull(1)?.length ?: 0
        val codeBytes = when {
            spaceWidth >= 4 -> 2
            spaceWidth > 0 -> 1
            text.contains("Identity") -> 2
            else -> 1
        }
        return CMap(codeBytes, map)
    }

    private fun decodeUtf16(hex: String): String? {
        val bytes = hexToBytes(hex) ?: return null
        if (bytes.isEmpty()) return ""
        if (bytes.size == 1) return String(bytes, winAnsi)
        if (bytes.size % 2 != 0) return null
        return runCatching { String(bytes, Charsets.UTF_16BE) }.getOrNull()
    }

    private fun hexToBytes(hex: String): ByteArray? {
        val digits = StringBuilder(hex.length)
        for (ch in hex) {
            if (ch.isDigit() || ch in 'a'..'f' || ch in 'A'..'F') digits.append(ch)
        }
        if (digits.isEmpty()) return ByteArray(0)
        val padded = if (digits.length % 2 == 1) "0" + digits.toString() else digits.toString()
        val out = ByteArray(padded.length / 2)
        var idx = 0
        while (idx < out.size) {
            val hi = hexDigit(padded[idx * 2])
            val lo = hexDigit(padded[idx * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[idx] = (((hi shl 4) or lo) and 0xFF).toByte()
            idx++
        }
        return out
    }

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }

    private fun hexToInt(hex: String): Int? {
        if (hex.isEmpty() || hex.length > 8) return null
        var value = 0L
        for (ch in hex) {
            val digit = hexDigit(ch)
            if (digit < 0) return null
            value = value * 16 + digit
        }
        return if (value in 0..Int.MAX_VALUE.toLong()) value.toInt() else null
    }

    private fun normalize(raw: StringBuilder, maxChars: Int, trustDecoded: Boolean): String? {
        if (raw.isEmpty()) return null
        val filtered = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '\n' || ch == '\r' -> filtered.append('\n')
                ch == '\t' -> filtered.append(' ')
                ch.code < 0x20 || ch.code == 0x7F -> Unit
                ch.code == 0xFFFD -> Unit
                ch.code in 0xE000..0xF8FF -> Unit
                else -> filtered.append(ch)
            }
        }
        var collapsed = filtered.toString()
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\n[ ]*\n+"""), "\n")
            .trim()
        if (collapsed.isEmpty()) return null

        if (trustDecoded) {
            // Text resolved through a ToUnicode map is real content: only reject pure noise.
            val letters = collapsed.count { it.isLetterOrDigit() }
            if (letters == 0) return null
        } else {
            if (collapsed.length < MIN_PLAIN_TEXT_CHARS) return null
            val sample = if (collapsed.length > 4000) collapsed.substring(0, 4000) else collapsed
            var readable = 0
            for (ch in sample) {
                if (ch.isLetterOrDigit() || ch.isWhitespace()) {
                    readable++
                } else if (ch in ".,;:!?()[]{}<>/-_+=%'\"@#&*~|·，。；：！？（）【】《》、…—“”‘’") {
                    readable++
                }
            }
            if (readable.toFloat() / sample.length < 0.85f) return null
            val latinOrCjk = sample.count { ch ->
                ch.code in 0x4E00..0x9FFF || ch in 'a'..'z' || ch in 'A'..'Z'
            }
            if (latinOrCjk < 12) return null
        }

        if (collapsed.length > maxChars) collapsed = collapsed.substring(0, maxChars)
        return collapsed
    }
}
