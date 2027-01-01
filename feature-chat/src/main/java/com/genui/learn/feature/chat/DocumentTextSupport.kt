package com.genui.learn.feature.chat

data class PendingFileAttachment(
    val id: String,
    val displayName: String,
    val contentText: String,
    val sizeBytes: Long,
)

internal const val FILE_HEADER_PREFIX = "[文件: "

internal data class ParsedUserContent(
    val text: String,
    val fileNames: List<String>,
)

/** Fence longer than any backtick run inside [content] so file text can never close it early. */
internal fun fileFenceFor(content: String): String {
    var longestRun = 0
    var currentRun = 0
    for (ch in content) {
        if (ch == '`') {
            currentRun++
            if (currentRun > longestRun) longestRun = currentRun
        } else {
            currentRun = 0
        }
    }
    return "`".repeat(maxOf(3, longestRun + 1))
}

/**
 * Splits stored "[文件: name]" fenced blocks out of a user message so the transcript can show
 * a compact file chip instead of dumping the whole payload (and any binary noise) into the bubble.
 */
internal fun splitUserFileBlocks(raw: String): ParsedUserContent {
    if (!raw.contains(FILE_HEADER_PREFIX)) return ParsedUserContent(raw.trim(), emptyList())
    val names = ArrayList<String>()
    val text = StringBuilder()
    var i = 0
    val n = raw.length
    var lineStart = true
    while (i < n) {
        if (lineStart && raw.startsWith(FILE_HEADER_PREFIX, i)) {
            val nameEnd = raw.indexOf(']', i + FILE_HEADER_PREFIX.length)
            if (nameEnd > 0) {
                var pos = nameEnd + 1
                if (pos < n && raw[pos] == '\n') pos++
                var fenceLen = 0
                while (pos + fenceLen < n && raw[pos + fenceLen] == '`') fenceLen++
                if (fenceLen >= 3) {
                    val fence = "`".repeat(fenceLen)
                    var searchFrom = pos + fenceLen
                    var closeAt = -1
                    var fallback = -1
                    while (true) {
                        val idx = raw.indexOf(fence, searchFrom)
                        if (idx < 0) break
                        val after = idx + fenceLen
                        val atLineStart = idx == 0 || raw[idx - 1] == '\n'
                        val atLineEnd = after >= n || raw[after] == '\n' || raw[after] == '\r'
                        if (atLineStart && atLineEnd) {
                            fallback = idx
                            // A real closing fence is followed by a blank line, EOF, or the next
                            // file header. Legacy 3-tick bodies may embed fenced code, so a fence
                            // followed by more body text must not end the block.
                            var rest = after
                            while (rest < n && (raw[rest] == '\r' || raw[rest] == ' ' || raw[rest] == '\t')) rest++
                            val followedByBreak = rest >= n || raw[rest] == '\n'
                            val nextLineStart = if (followedByBreak) rest + 1 else -1
                            val lineEnd = if (nextLineStart >= 0) raw.indexOf('\n', nextLineStart) else -1
                            val nextLine = if (nextLineStart >= 0) {
                                raw.substring(nextLineStart, if (lineEnd >= 0) lineEnd else n).trim()
                            } else {
                                "x"
                            }
                            if (rest >= n || nextLine.isEmpty() || nextLine.startsWith(FILE_HEADER_PREFIX)) {
                                closeAt = idx
                                break
                            }
                        }
                        searchFrom = after
                    }
                    if (closeAt < 0) closeAt = fallback
                    if (closeAt >= 0) {
                        names.add(raw.substring(i + FILE_HEADER_PREFIX.length, nameEnd).trim())
                        var next = closeAt + fenceLen
                        while (next < n && (raw[next] == '\n' || raw[next] == '\r')) next++
                        i = next
                        lineStart = true
                        continue
                    }
                }
            }
        }
        val ch = raw[i]
        text.append(ch)
        lineStart = ch == '\n'
        i++
    }
    return ParsedUserContent(text.toString().trim(), names)
}
internal sealed interface DocumentParse {
    data class Text(val attachment: PendingFileAttachment) : DocumentParse
    data class Unreadable(val name: String) : DocumentParse
    data class UnsupportedBinary(val name: String) : DocumentParse
    data class Empty(val name: String, val kind: String) : DocumentParse
}
