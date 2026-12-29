package app.zerohead.mobile.lib

import app.zerohead.mobile.model.MemoryPageInfo

/* Links from one memory page to another, found by the same rules as `crates/memory/src/graph.rs`. */

private const val PAGE = "zerohead-page:"
private val code = Regex("""(?ms)^(```|~~~).*?(^\1|\z)|`[^`\n]+`""")
private val wiki = Regex("""(?<!!)\[\[([^\[\]\n|#]+)(?:#[^\[\]\n|]*)?(?:\|([^\[\]\n]+))?]]""")

/** `[[Pricing|our prices]]` as a link that a press can follow. In code it stays as it was written. */
internal fun withPageLinks(text: String): String {
    val out = StringBuilder()
    var at = 0
    fun words(part: String) = wiki.replace(part) { found ->
        val target = found.groupValues[1].trim()
        val label = found.groupValues[2].trim().ifEmpty { target }
        if (target.isEmpty()) found.value else "[$label]($PAGE${encoded(target)})"
    }
    for (found in code.findAll(text)) {
        out.append(words(text.substring(at, found.range.first))).append(found.value)
        at = found.range.last + 1
    }
    return out.append(words(text.substring(at))).toString()
}

/** The page that [address] in the page [from] means, or null when it is none of [pages]. */
internal fun pageOf(address: String, from: String, pages: List<MemoryPageInfo>): String? {
    if (address.startsWith(PAGE)) return named(decoded(address.removePrefix(PAGE)), pages)
    if (Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE).containsMatchIn(address) || address.startsWith('#')) return null
    val path = decoded(address.trim().substringBefore('#').substringBefore('?'))
    if (path.isEmpty()) return null
    val whole = path.removePrefix("/").removePrefix("memory/page/").trimStart('/')
    known(whole, pages)?.let { return it }
    val parts = from.split('/').dropLast(1).toMutableList()
    for (part in path.split('/')) when (part) {
        "", "." -> {}
        ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
        else -> parts += part
    }
    return known(parts.joinToString("/"), pages)
}

private fun known(path: String, pages: List<MemoryPageInfo>) = pages.firstOrNull { it.path == path || it.path == "$path.md" }?.path

private fun named(target: String, pages: List<MemoryPageInfo>): String? {
    val name = target.trimStart('/').replace('\\', '/')
    return known(name, pages)
        ?: pages.firstOrNull { it.title.equals(name, ignoreCase = true) }?.path
        ?: pages.firstOrNull { it.path.substringAfterLast('/').removeSuffix(".md").equals(name.removeSuffix(".md"), ignoreCase = true) }?.path
}

private fun encoded(text: String) = text.encodeToByteArray().joinToString("") { byte ->
    val sign = byte.toInt().toChar()
    if (byte > 0 && (sign.isLetterOrDigit() || sign in "-_./")) "$sign" else "%" + (byte.toInt() and 0xff).toString(16).uppercase().padStart(2, '0')
}

private fun decoded(text: String): String {
    if ('%' !in text) return text
    val out = ArrayList<Byte>()
    var at = 0
    val bytes = text.encodeToByteArray()
    while (at < bytes.size) {
        val hex = if (bytes[at] == '%'.code.toByte() && at + 2 < bytes.size) bytes.decodeToString(at + 1, at + 3).toIntOrNull(16) else null
        out += hex?.toByte() ?: bytes[at]
        at += if (hex != null) 3 else 1
    }
    return out.toByteArray().decodeToString()
}
