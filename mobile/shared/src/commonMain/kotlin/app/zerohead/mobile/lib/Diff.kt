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
