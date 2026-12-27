package app.zerohead.mobile.lib

data class FolderCrumb(val label: String, val path: String)

private val drive = Regex("""^([A-Za-z]:)[\\/](.*)$""")
private val separators = Regex("""[\\/]+""")

fun looksAbsoluteFolder(path: String): Boolean {
    val value = path.trim()
    return value.startsWith("/") || value.startsWith("\\\\") || drive.matches(value)
}

fun folderCrumbs(path: String): List<FolderCrumb> {
    val value = path.trim()
    if (value.isEmpty()) return emptyList()
    val match = drive.matchEntire(value)
    val (anchor, parts, separator) = when {
        value.startsWith("\\\\") -> {
            val parts = value.drop(2).split(separators).filter(String::isNotEmpty)
            if (parts.size < 2) return listOf(FolderCrumb(value, value))
            Triple("\\\\${parts[0]}\\${parts[1]}", parts.drop(2), "\\")
        }
        match != null -> Triple(match.groupValues[1].uppercase() + "\\", match.groupValues[2].split(separators), "\\")
        value.startsWith("/") -> Triple("/", value.split('/'), "/")
        else -> return listOf(FolderCrumb(value, value))
    }
    return buildList {
        var current = anchor
        add(FolderCrumb(anchor, current))
        for (part in parts.filter(String::isNotEmpty)) {
            current = current.removeSuffix(separator) + separator + part
            add(FolderCrumb(part, current))
        }
    }
}
