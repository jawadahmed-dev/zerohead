package app.zerohead.mobile.lib

/* A Markdown text as one plain line, for a list: `plainLine` and `stripInlineMarkdown` of `web/src/lib/inbox.ts`. */

private val headMarks = Regex("""^#{1,6}\s+""")
private val tailMarks = Regex("""\s+#+\s*$""")
private val quoteMarks = Regex("""^(?:>\s*)+""")
private val listMark = Regex("""^(?:[-*+]|\d+[.)])\s+""")
private val checkMark = Regex("""^\[[ xX]]\s+""")
private val link = Regex("""!?\[([^]\n]*)]\((?:[^()\n]|\([^()\n]*\))*\)""")
private val codeSpan = Regex("`([^`]+)`")
private val kept = Regex("\uE000(\\d+)\uE001")
private val around = listOf(
    Regex("""~~([^~\n]+)~~"""), Regex("""\*\*\*([^*\n]+)\*\*\*"""), Regex("""___([^_\n]+)___"""), Regex("""\*\*([^*\n]+)\*\*"""), Regex("""__([^_\n]+)__"""),
    Regex("""(?<!\*)\*(?!\s)([^*\n]+?)(?<!\s)\*"""), Regex("""(?<![0-9a-zA-Z_])_(?!\s)([^_\n]+?)(?<!\s)_(?![0-9a-zA-Z])"""),
)
private val escaped = Regex("""\\([\\`*_\[\]()<>|~:#!+-])""")
private val spaces = Regex("""\s+""")
private val fenceMark = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")
private val rule = Regex("""^ {0,3}([-*_])(?:[ \t]*\1){2,}[ \t]*$""")
private val tableDivider = Regex("""^\|?[ \t]*:?-{3,}:?[ \t]*(?:\|[ \t]*:?-{3,}:?[ \t]*)+\|?$""")

/** One line without its marks. What stands in a code span stays as it was written. */
private fun withoutMarks(line: String): String {
    var text = line.trim()
    for (mark in listOf(headMarks, tailMarks, quoteMarks, listMark, checkMark)) text = text.replace(mark, "")
    text = text.replace(link, "$1")
    val code = mutableListOf<String>()
    text = codeSpan.replace(text) { span ->
        code += span.groupValues[1]
        "\uE000${code.lastIndex}\uE001"
    }
    // Marks inside marks come off one layer at a time.
    repeat(4) { for (mark in around) text = text.replace(mark, "$1") }
    text = text.replace(escaped, "$1")
    return kept.replace(text) { code[it.groupValues[1].toInt()] }
}

private fun isTableRow(line: String) = line.trim().let { it.contains('|') && (it.startsWith('|') || it.endsWith('|') || it.count { sign -> sign == '|' } > 1) }

/**
 * The words of a Markdown text without its marks. Lines that only draw something (a fence, a rule, the
 * line under a table's head) are left out, and what stands in a code block stays as it was written.
 */
fun plainLine(markdown: String): String {
    val words = mutableListOf<String>()
    var fence: String? = null
    for (line in markdown.lines()) {
        val mark = fenceMark.find(line)?.groupValues
        val open = fence
        when {
            open != null -> if (mark != null && mark[1].startsWith(open) && mark[2].isBlank()) fence = null else words += line
            mark != null && !(mark[1][0] == '`' && '`' in mark[2]) -> fence = mark[1]
            rule.matches(line) || tableDivider.matches(line.trim()) -> Unit
            isTableRow(line) -> words += line.trim().removePrefix("|").removeSuffix("|").split('|').map(::withoutMarks).filter(String::isNotBlank).joinToString(", ")
            else -> words += withoutMarks(line)
        }
    }
    return words.joinToString(" ").replace(spaces, " ").trim()
}
