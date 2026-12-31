package app.zerohead.mobile.screens.data

import app.zerohead.mobile.lib.here
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.model.AgentsHold
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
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

/** The same from what a file says about itself. */
internal fun dateWords(iso: String, zone: TimeZone = here): String = runCatching { Instant.parse(iso) }.getOrNull()?.let { dateWords(it, zone) } ?: iso

private fun monthWord(month: Month): String = month.name.lowercase().replaceFirstChar(Char::uppercase)

/** "29 December 2026, 14:05". */
internal fun dateWords(at: Instant, zone: TimeZone = here): String {
    val then = at.toLocalDateTime(zone)
    return "${then.day} ${monthWord(then.month)} ${then.year}, ${then.hour.toString().padStart(2, '0')}:${then.minute.toString().padStart(2, '0')}"
}

/**
 * Whether a file from [savedAt] may still be called everything. That nothing was done since can be seen
 * only in part ([app.zerohead.mobile.data.YourDataApi.workSince]), so after an hour nobody relies on it.
 * The clock of a zerohead in Linux on Windows can be a little ahead.
 */
internal fun isStillEverything(savedAt: Instant, now: Instant): Boolean = now - savedAt in (-5).minutes..1.hours

/** The name a file gets unless somebody writes another one. */
internal fun fileNameFor(now: Instant, zone: TimeZone = here): String = "zerohead ${now.toLocalDateTime(zone).date}.zerohead"

internal fun leftWords(left: Duration): String = when {
    left.inWholeSeconds < 60 -> "Less than a minute left"
    left.inWholeMinutes < 2 -> "About a minute left"
    left.inWholeMinutes < 90 -> "About ${left.inWholeMinutes} minutes left"
    else -> "About ${(left.inWholeMinutes + 30) / 60} hours left"
}

internal fun counted(count: Int, one: String, many: String = "${one}s"): String = if (count == 1) "1 $one" else "$count $many"

private val AgentsHold.there: String get() = detail?.takeIf(String::isNotBlank) ?: "another computer"

/** Why no agent starts, in a sentence or two. One this app does not know says so. [here] is for the app on the same computer. */
internal fun holdWords(hold: AgentsHold, here: Boolean = true): String = when (hold.reason) {
    "signed_out" -> "Your agents are on hold, because this computer was signed out of your account."
    "removed" -> "Your agents are on hold, because this computer was removed from your account."
    "closed" -> "Your agents are on hold, because your account was deleted."
    "elsewhere" -> "Your agents are on hold ${if (here) "here" else "on this computer"}, because your companies now run on ${hold.there}. So nothing is done, and paid for, twice."
    "restored" -> "Your companies came from a saved file. Your agents are on hold until you start them ${if (here) "here" else "in zerohead on that computer"}."
    "export" -> "Everything is being saved to a file. New work waits until it is done."
    else -> "Your agents are on hold. Update this app to see why."
}

/**
 * What to do when the computer that has the agents now is gone. [here] is for the app on this computer,
 * and [signedIn] when it can take them back by itself.
 */
internal fun backWords(hold: AgentsHold, here: Boolean, signedIn: Boolean): String {
    val gone = "If ${hold.detail?.takeIf(String::isNotBlank) ?: "that computer"} is gone for good, "
    return gone + when {
        !here -> "open zerohead on this computer itself to let them work again."
        signedIn -> "you can run them here again."
        else -> "sign in here again to run them on this computer."
    }
}

/** Before the agents are taken back from [computer]. What it did stays there, because only its place in the account moves. */
internal fun takeBackWords(computer: String?): String =
    offThere(computer.orEmpty()) + " Your companies are here as they were before they moved. What was done on ${computer?.takeIf(String::isNotBlank) ?: "the other computer"} since then is not here."

/** Before agents start on one computer, about the other one: closing its app stops nothing. */
internal fun offThere(computer: String): String = stillRunning(computer) + " Remove zerohead there, or switch that computer off."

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
private fun localNames(scope: String) = DATA_NAMES.lines().map { it.split(' ') }
    .filter { it.first() == scope && it[2] == "local" && it[1] != "prefix" }
    .flatMap { it.drop(3) }.toSet()
private val OWN = localNames("home")
private val OF_A_COMPANY = localNames("company")
private val MADE_AGAIN = setOf("node_modules", "target", ".venv")

/** [names] are zerohead's own, such as `companies/<id>/browser`. [companies] are their names by ID. */
internal fun leftOut(names: List<String>, companies: Map<String, String>, now: Instant = Clock.System.now(), zone: TimeZone = here): LeftOut {
    var again = 0
    var own = false
    val unexpected = mutableListOf<String>()
    val all = names.map { name ->
        val parts = name.replace('\\', '/').split('/')
        val company = parts.getOrNull(1).takeIf { parts.first() == "companies" }
        // One this app does not know stands as the computer says it.
        val said = if (company != null && company in companies) (listOf(companies.getValue(company)) + parts.drop(2)).joinToString("/") else name
        when {
            parts.last() in MADE_AGAIN -> again++
            parts.size == 1 && isOwn(parts.single()) || company != null && parts.size == 3 && isOwn(parts[2], OF_A_COMPANY) -> own = true
            else -> unexpected += if (parts.size == 1) beforeWords(name, now, zone) ?: said else said
        }
        said
    }
    return LeftOut(unexpected, again, own, all)
}

/** The end of the name is when the folder was made, in UTC. */
private val BEFORE = Regex("""\bbefore-restore-(?:(\d{4}-\d{2}-\d{2})-(\d{2})(\d{2})(\d{2}))?""")
private val SIZE = Regex("""\((\d+) bytes\)$""")

/**
 * "What was here before you opened a saved file on 12 December, 1.2 GB", for what the computer calls
 * "Previous data: before-restore-2026-12-12-101500 (1200000000 bytes)". Null for anything else. It is not
 * said to be companies: a file is only opened where there are none, or only those of another file.
 */
private fun beforeWords(name: String, now: Instant, zone: TimeZone): String? {
    val (day, hour, minute, second) = BEFORE.find(name)?.destructured ?: return null
    val at = runCatching { Instant.parse("${day}T$hour:$minute:${second}Z") }.getOrNull()?.toLocalDateTime(zone)
    val what = when {
        at != null -> "What was here before you opened a saved file on ${at.day} ${monthWord(at.month)}" + if (at.year == now.toLocalDateTime(zone).year) "" else " ${at.year}"
        "before-restore-recovery-" in name -> "What came from a saved file that was not opened to its end"
        else -> "What was here before you opened a saved file"
    }
    return listOfNotNull(what, SIZE.find(name)?.groupValues?.get(1)?.toLongOrNull()?.let(::sizeWords)).joinToString(", ")
}

/** By whole names: what only looks like one of zerohead's is a loss to somebody. */
private fun isOwn(name: String, known: Set<String> = OWN): Boolean = name in known ||
    listOf("instance.sqlite", "company.sqlite", "skills-index.sqlite", "memory-index.sqlite", "cli-device.lock", ".saving-").any(name::startsWith)

/** "Ada and Bo", and "Ada, Bo and 7 more" when there are many. */
internal fun someOf(names: List<String>, most: Int = 6): String =
    if (names.size <= most) nameList(names) else names.take(most - 1).joinToString(", ") + " and ${names.size - most + 1} more"
