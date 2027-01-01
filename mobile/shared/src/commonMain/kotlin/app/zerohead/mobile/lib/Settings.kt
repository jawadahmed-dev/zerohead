package app.zerohead.mobile.lib

import app.zerohead.mobile.model.ReleaseNoteEntry
import app.zerohead.mobile.model.UpdateStatus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

val updateModes = mapOf(
    "off" to ("Off" to "Updates when you ask. Once it is 5 versions behind, it updates by itself."),
    "notify" to ("Notify" to "Checks every day and tells you. Once it is 5 versions behind, it updates by itself."),
    "auto" to ("Automatic" to "Checks every day and updates by itself, between runs."),
)

/** From the download until the new version is trusted. */
fun UpdateStatus.inProgress(): Boolean = phase.state !in setOf("idle", "done")

/** A version waits, this computer can take it, and nothing goes on. */
fun UpdateStatus.canApply(): Boolean = available != null && canUpdate && !inProgress()

fun UpdateStatus.line(now: Long): String {
    val target = phase.version ?: available ?: running
    when (phase.state) {
        "checking" -> return "Checking for a new version."
        "downloading" -> return "Downloading $target."
        "waiting" -> return if (runsGoing > 0) {
            "Updating to $target: waiting for $runsGoing ${if (runsGoing == 1) "run" else "runs"} to end."
        } else "Updating to $target: no run is going, so it starts now."
        "ready" -> return detail ?: "Updating to $target: getting ready to restart."
        "restarting" -> return detail ?: "Restarting to finish the update to $target."
        "trial" -> return "zerohead $running has just started. Runs begin again in a moment."
    }
    val words = result?.trim().orEmpty()
    if (available != null && words != "The update to $available did not finish.") return "$available is available."
    if (words.isEmpty()) return "zerohead $running. Not checked yet."
    if (words == "Up to date.") {
        val whenChecked = checkedAt?.let { ", checked ${agoWords(it, now)}" }.orEmpty()
        val failing = lastError?.let { " Checks have been failing: $it" }.orEmpty()
        return "zerohead $running. Up to date$whenChecked.$failing"
    }
    val date = finishedAt?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(here) } ?: return words
    val day = "${date.day} ${date.month.name.lowercase().take(3).replaceFirstChar(Char::titlecase)}"
    val short = Regex("""(Updated to \S+|\S+ did not start, so zerohead went back to \S+|The update to \S+ did not finish)\.""")
    return if (short.matches(words)) "${words.dropLast(1)} on $day." else "$day: $words"
}

fun whatsNewHeading(notes: List<ReleaseNoteEntry>) = when (notes.size) {
    0 -> "What's new"
    1 -> "What's new in ${notes.first().version}"
    else -> "What's new in ${notes.last().version}–${notes.first().version}"
}

fun runLimitValue(input: String, min: Int, max: Int): Int? =
    input.trim().takeIf { it.matches(Regex("[0-9]+")) }?.toIntOrNull()?.takeIf { it in min..max }

fun toolLine(info: app.zerohead.mobile.model.HarnessInfo): String {
    val run = info.install?.run
    if (run?.state == "running") return "Installing…"
    return when (info.state) {
        "not_installed" -> when (run?.state) {
            "succeeded" -> "Installed, but zerohead could not find it. Give its full path."
            "failed" -> "Not installed. The install failed."
            else -> "Not installed"
        }
        "connected" -> {
            if (info.missing) return "Connected, but the program is gone"
            val signIn = when (info.check?.signIn) {
                "signed_in" -> "signed in"
                "not_signed_in" -> "not signed in"
                else -> null
            }
            listOfNotNull("Connected", info.version, signIn).joinToString(" · ")
        }
        "not_connected" -> "Installed, not connected"
        else -> info.state
    }
}

fun openRouterSlugProblem(slug: String): String? = when {
    slug.isEmpty() -> "Name a model, such as anthropic/claude-sonnet-4-5."
    slug.any { it.isWhitespace() || it.isISOControl() } -> "A model name has no spaces."
    slug.startsWith("-") -> "A model name cannot start with -."
    slug.indexOf('/') !in 1 until slug.lastIndex -> "A model name looks like vendor/model, such as anthropic/claude-sonnet-4-5."
    else -> null
}

fun fallbackLabel(target: app.zerohead.mobile.model.FallbackTarget): String {
    val paid = isPaidFallback(target)
    val name = if (paid) "OpenRouter" else adapterLabel(target.adapter)
    val model = target.model.orEmpty().trim()
    val shown = if (paid) model.removePrefix("openrouter/").ifEmpty { "default" } else model
    val parts = listOf(shown, target.effort.orEmpty().trim()).filter(String::isNotEmpty)
    return if (parts.isEmpty()) name else "$name (${parts.joinToString(" · ")})"
}

fun validOperatorModel(value: String): Boolean {
    val model = value.trim()
    if (!model.startsWith("openrouter/")) return false
    val slug = model.removePrefix("openrouter/")
    return slug.length <= 160 && !slug.startsWith("openrouter/") &&
        Regex("[A-Za-z0-9][A-Za-z0-9._-]*/[A-Za-z0-9][A-Za-z0-9._-]*").matches(slug)
}

fun browserDomains(value: String): List<String> =
    value.split('\n', ',').map { it.trim().lowercase() }.filter(String::isNotEmpty).distinct()

fun isPaidFallback(target: app.zerohead.mobile.model.FallbackTarget): Boolean =
    (target.adapter == "pi" && target.provider == "openrouter") ||
        (target.adapter in setOf("pi", "opencode") && target.model?.trim()?.startsWith("openrouter/") == true)
