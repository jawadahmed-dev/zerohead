package app.zerohead.mobile.lib

import app.zerohead.mobile.model.MemoryPageInfo

internal val memoryFolders = linkedMapOf(
    "decisions" to "Decisions",
    "skills" to "Skills",
    "knowledge" to "Knowledge",
    "notes" to "Notes",
    "people" to "People",
    "handoffs" to "Handoffs",
)

internal fun newMemoryPath(folder: String, input: String): String {
    val name = input.trim().trimStart('/')
    require(name.isNotEmpty()) { "File name is required." }
    require('\\' !in name && ".." !in name) { "File name cannot contain backslashes or parent paths (..)." }
    val filename = if (name.endsWith(".md")) name else "$name.md"
    require(filename.split('/').none { it.isEmpty() || it.startsWith('.') || it.any { ch -> ch in "<>:\"|?*" } }) {
        "File name contains invalid path characters."
    }
    return "${folder.trim().trim('/')}/$filename"
}

internal fun memoryHeading(pages: Int, proposals: Int, owner: String?): Pair<String, String> {
    val count = countWord(pages).replaceFirstChar { it.uppercase() }
    val pageWords = "$count ${if (pages == 1) "page" else "pages"}"
    val readers = if (owner == null) "Agents cannot read" else "$owner cannot read"
    return when {
        proposals > 0 -> {
            val waiting = countWord(proposals).replaceFirstChar { it.uppercase() }
            val title = "$waiting ${if (proposals == 1) "page waits" else "pages wait"} for your review."
            title to if (pages == 0) "$readers it until you approve it." else
                "$pageWords in memory besides. $readers what waits until you approve it."
        }
        pages == 0 -> "Memory is empty." to "Write a page, or let ${owner ?: "an agent"} write one as it works."
        else -> "$pageWords in memory." to if (owner == null) "Your agents read them before they work." else
            "Only $owner reads ${if (pages == 1) "it" else "them"}, before it works."
    }
}

internal fun List<MemoryPageInfo>.byMemoryRecency(): List<MemoryPageInfo> =
    sortedWith(compareByDescending<MemoryPageInfo> { it.changedAt ?: 0 }.thenBy { it.path })

internal fun withoutMemoryTitle(content: String, title: String): String {
    val heading = Regex("""^\s*#[ \t]+(.+?)[ \t]*(?:\r?\n|$)""").find(content)
    if (heading?.groupValues?.get(1)?.trim() != title.trim()) return content
    return content.substring(heading.range.last + 1).replaceFirst(Regex("""^\s*\n"""), "")
}
