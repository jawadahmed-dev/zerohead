package app.zerohead.mobile.screens.data

import app.zerohead.mobile.lib.here
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.model.AgentsHold
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Instant

/* What is said about somebody's data (`plan/61` §5). */

internal const val WITHOUT_THE_PASSWORD = "We cannot open this file without the password. If you forget it, the file is lost."

/** [computer] is the one the file came from. */
internal fun stillRunning(computer: String): String =
    "Is zerohead still running on ${computer.ifBlank { "the other computer" }}? Then the same work would be done, and paid for, twice."

/** "3.5 GB". A disk and a file are counted in thousands, as the systems show them. */
internal fun sizeWords(bytes: Long): String {
    var unit = 1L
    var name = "bytes"
    for ((next, word) in listOf(1_000L to "kB", 1_000_000L to "MB", 1_000_000_000L to "GB", 1_000_000_000_000L to "TB")) {
        if (bytes < next) break
        unit = next
        name = word
    }
    if (unit == 1L) return if (bytes == 1L) "1 byte" else "$bytes $name"
    val whole = bytes / unit
    val tenth = bytes % unit * 10 / unit
    return if (whole >= 100 || tenth == 0L) "$whole $name" else "$whole.$tenth $name"
}

/** "29 December 2026, 14:05", from what a file says about itself. */
internal fun dateWords(iso: String, zone: TimeZone = here): String {
    val then = runCatching { Instant.parse(iso) }.getOrNull()?.toLocalDateTime(zone) ?: return iso
    val month = then.month.name.lowercase().replaceFirstChar(Char::uppercase)
    return "${then.day} $month ${then.year}, ${then.hour.toString().padStart(2, '0')}:${then.minute.toString().padStart(2, '0')}"
}

/** The name a file gets unless somebody writes another one. */
internal fun fileNameFor(now: Instant, zone: TimeZone = here): String = "zerohead ${now.toLocalDateTime(zone).date}.zerohead"

internal fun leftWords(left: Duration): String = when {
    left.inWholeSeconds < 60 -> "Less than a minute left"
    left.inWholeMinutes < 2 -> "About a minute left"
    left.inWholeMinutes < 90 -> "About ${left.inWholeMinutes} minutes left"
    else -> "About ${(left.inWholeMinutes + 30) / 60} hours left"
}

internal fun counted(count: Int, one: String, many: String = "${one}s"): String = if (count == 1) "1 $one" else "$count $many"

/** Why no agent starts, in a sentence or two. One this app does not know says so. [here] is for the app on the same computer. */
internal fun holdWords(hold: AgentsHold, here: Boolean = true): String = when (hold.reason) {
    "signed_out" -> "Your agents are on hold, because this computer was signed out of your account."
    "removed" -> "Your agents are on hold, because this computer was removed from your account."
    "closed" -> "Your agents are on hold, because your account was deleted."
    "elsewhere" -> "Your agents are on hold ${if (here) "here" else "on this computer"}, because your companies now run on ${hold.detail?.takeIf(String::isNotBlank) ?: "another computer"}. So nothing is done, and paid for, twice."
    "restored" -> "Your companies came from a saved file. Your agents are on hold until you start them ${if (here) "here" else "in zerohead on that computer"}."
    "export" -> "Everything is being saved to a file. New work waits until it is done."
    else -> "Your agents are on hold. Update this app to see why."
}

/** A person may simply end these. The others end in their own way. */
internal fun mayRelease(hold: AgentsHold): Boolean = hold.reason in setOf("signed_out", "removed", "closed")

/** What is not in a file, in the order in which it matters. */
internal class LeftOut(
    /** Nobody expected these to stay behind. */
    val unexpected: List<String>,
    /** Folders of agents that their programs make again. */
    val madeAgain: Int,
    /** There is something of this computer itself, such as its sign-in, logs and updates. */
    val ofThisComputer: Boolean,
    /** Everything by its name. */
    val all: List<String>,
)

/** Files and folders of zerohead that belong to one computer (`plan/61` §11, "Out"). */
private val OWN = setOf(
    "access.json", "app.json", "browser", "cli-device.json", "composio", "connect-link.json", "connect-remotes.json", "logs", "sandbox-staging", "tmp",
    "tui-device.json", "updates", "voice",
)
private val OF_A_COMPANY = setOf("browser", "worktrees", "tmp", "sandbox-staging")
private val MADE_AGAIN = setOf("node_modules", "target", ".venv")

/** [names] are zerohead's own, such as `companies/<id>/browser`. [companies] are their names by ID. */
internal fun leftOut(names: List<String>, companies: Map<String, String>): LeftOut {
    var again = 0
    var own = false
    val unexpected = mutableListOf<String>()
    val all = names.map { name ->
        val parts = name.replace('\\', '/').split('/')
        val company = parts.getOrNull(1).takeIf { parts.first() == "companies" }
        val said = if (company != null && company in companies) (listOf(companies.getValue(company)) + parts.drop(2)).joinToString("/") else name
        when {
            parts.last() in MADE_AGAIN -> again++
            parts.size == 1 && isOwn(parts.single()) || company != null && parts.size == 3 && isOwn(parts[2], OF_A_COMPANY) -> own = true
            else -> unexpected += said
        }
        said
    }
    return LeftOut(unexpected, again, own, all)
}

private fun isOwn(name: String, known: Set<String> = OWN): Boolean = name in known || "index" in name || ".sqlite" in name || name.endsWith(".lock") ||
    listOf("before-restore-", ".saving-", ".restore-").any(name::startsWith)

/** "Ada and Bo", and "Ada, Bo and 7 more" when there are many. */
internal fun someOf(names: List<String>, most: Int = 6): String =
    if (names.size <= most) nameList(names) else names.take(most - 1).joinToString(", ") + " and ${names.size - most + 1} more"
