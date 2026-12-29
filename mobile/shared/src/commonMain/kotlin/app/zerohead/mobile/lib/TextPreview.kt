package app.zerohead.mobile.lib

/** A table for the window. [clipped] when the file has more than is here. */
class CsvTable(val rows: List<List<String>>, val clipped: Boolean)

/** More than this of a file is not drawn. */
const val PREVIEW_BYTES = 256 * 1024
private const val ROWS = 100
private const val COLUMNS = 40

/** The start of a file as text. A letter that the cut went through is left out. */
fun previewText(bytes: ByteArray): String {
    if (bytes.size <= PREVIEW_BYTES) return bytes.decodeToString().removePrefix("\uFEFF")
    var end = PREVIEW_BYTES
    while (end > 0 && bytes[end].toInt() and 0xC0 == 0x80) end--
    return bytes.decodeToString(0, end).removePrefix("\uFEFF")
}

/** `csvPreview` of `web/src/lib/documents.ts`: line breaks and doubled quotes inside quotes stay, and a formula is only text. */
fun csvTable(text: String): CsvTable {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var clipped = false
    fun cell() {
        if (row.size < COLUMNS) row += field.toString() else clipped = true
        field.clear()
    }
    var at = 0
    while (at < text.length) {
        if (rows.size == ROWS) return CsvTable(rows, true)
        val c = text[at]
        when {
            quoted && c != '"' -> field.append(c)
            quoted && text.getOrNull(at + 1) == '"' -> { field.append(c); at++ }
            quoted -> quoted = false
            field.isEmpty() && c == '"' -> quoted = true
            c == ',' -> cell()
            c == '\r' || c == '\n' -> {
                if (c == '\r' && text.getOrNull(at + 1) == '\n') at++
                cell()
                rows += row
                row = mutableListOf()
            }
            else -> field.append(c)
        }
        at++
    }
    if (row.isNotEmpty() || field.isNotEmpty() || text.endsWith('"')) {
        cell()
        rows += row
    }
    return CsvTable(rows, clipped)
}
