package app.zerohead.mobile.lib

internal enum class DiffKind { ADDED, REMOVED, SAME, GAP }

internal class DiffLine(val kind: DiffKind, val text: String)

/**
 * What a change did, line by line, without the parts only a developer reads: no file headers and no
 * line numbers (`PlainDiff` in `DiffView.tsx`).
 */
internal fun diffLines(diff: String): List<DiffLine> {
    var inside = false
    val lines = buildList {
        for (line in diff.replace("\r\n", "\n").removeSuffix("\n").split('\n')) when {
            line.startsWith("diff --git ") -> inside = false
            line.startsWith("@@") -> {
                inside = true
                add(DiffLine(DiffKind.GAP, ""))
            }
            // Git's note about a last line without a line end is not text of the page.
            !inside || line.startsWith("\\ ") -> {}
            line.startsWith("+") -> add(DiffLine(DiffKind.ADDED, line.drop(1)))
            line.startsWith("-") -> add(DiffLine(DiffKind.REMOVED, line.drop(1)))
            else -> add(DiffLine(DiffKind.SAME, line.removePrefix(" ")))
        }
    }
    return lines.dropWhile { it.kind == DiffKind.GAP }
}

private const val PART_LINES = 200
private const val PART_CHARS = 12_000

/** The same lines in parts that can each be drawn and read at once. Nothing is left out, and a very long line goes on in the next. */
internal fun diffParts(lines: List<DiffLine>): List<List<DiffLine>> {
    val parts = mutableListOf<List<DiffLine>>()
    var part = mutableListOf<DiffLine>()
    var chars = 0
    fun close() {
        if (part.isNotEmpty()) parts += part
        part = mutableListOf()
        chars = 0
    }
    for (line in lines) {
        var from = 0
        do {
            var to = minOf(from + PART_CHARS, line.text.length)
            if (to < line.text.length && line.text[to].isLowSurrogate()) to--
            if (part.size == PART_LINES || part.isNotEmpty() && chars + to - from > PART_CHARS) close()
            part += if (from == 0 && to == line.text.length) line else DiffLine(line.kind, line.text.substring(from, to))
            chars += to - from
            from = to
        } while (from < line.text.length)
    }
    close()
    return parts
}
