package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.TaskComment
import app.zerohead.mobile.model.RunLogEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong

data class StoryContext(
    val adapter: String? = null,
    val projectPath: String? = null,
    val connectors: Map<String, String> = emptyMap(),
    val pageTitles: Map<String, String> = emptyMap(),
)

data class StoryStep(val seq: Long, val at: Long, val text: String, val failed: Boolean = false, val unfinished: Boolean = false)
data class StoryWork(val text: String, val steps: List<StoryStep>, val failed: Boolean = false)
data class StoryPassage(val seq: Long, val at: Long, val words: String, val work: List<StoryWork>)
data class RunStory(
    val before: List<StoryWork>,
    val passages: List<StoryPassage>,
    val pending: StoryStep?,
    val lastStep: String?,
    val lastWords: String?,
    val result: String?,
    val outcome: String?,
    val error: String?,
    val changed: List<String>,
    val pagesRead: List<String>,
    val pagesWritten: List<String>,
)

private enum class ToolKind {
    READ, CHANGE, SEARCH, COMMAND, WEB_FETCH, WEB_SEARCH, HELPER, MEMORY_READ, MEMORY_SEARCH, CHAT_SEARCH, REACT, MEMORY_LIST, MEMORY_WRITE,
    TASK_GET, TASK_LIST, TASK_COMMENT, TASK_STATUS, TASK_CREATE, GO_ON, TRY_AGAIN, APPROVAL, APPROVED, INSTRUCTIONS, HIRE, DELETE, CONNECTOR, MCP,
}
private data class Tool(val kind: ToolKind, val server: String = "", val words: String = "")
private val ownTools = mapOf(
    "task_get" to ToolKind.TASK_GET, "task_list_mine" to ToolKind.TASK_LIST, "task_comment" to ToolKind.TASK_COMMENT,
    "task_set_status" to ToolKind.TASK_STATUS, "task_create" to ToolKind.TASK_CREATE, "memory_search" to ToolKind.MEMORY_SEARCH,
    "chat_search" to ToolKind.CHAT_SEARCH, "message_react" to ToolKind.REACT,
    "go_on_in_chat" to ToolKind.GO_ON, "task_try_again" to ToolKind.TRY_AGAIN,
    "memory_list" to ToolKind.MEMORY_LIST, "memory_read" to ToolKind.MEMORY_READ,
    "memory_write" to ToolKind.MEMORY_WRITE, "approval_request" to ToolKind.APPROVAL, "approval_run" to ToolKind.APPROVED,
    "set_my_instructions" to ToolKind.INSTRUCTIONS, "hire_agent" to ToolKind.HIRE, "delete_agent" to ToolKind.DELETE,
)
private val nativeTools = buildMap {
    fun names(kind: ToolKind, vararg names: String) { for (name in names) put(name, kind) }
    names(ToolKind.READ, "read", "notebookread", "view_file", "read_file")
    names(ToolKind.CHANGE, "edit", "multiedit", "write", "notebookedit", "file_change", "delete", "patch", "apply_patch",
        "replace_file_content", "multi_replace_file_content", "write_to_file", "write_file", "edit_file")
    names(ToolKind.SEARCH, "grep", "glob", "ls", "find", "list", "grep_search", "find_by_name", "list_dir")
    names(ToolKind.COMMAND, "bash", "command_execution", "shell", "run_command")
    names(ToolKind.WEB_FETCH, "webfetch")
    names(ToolKind.WEB_SEARCH, "websearch", "web_search")
    names(ToolKind.HELPER, "task")
}
private val prefix = Regex("^mcp__(.+?)__(.+)$")
private val ownPrefix = Regex("^zerohead[_-](.+)$")
private fun String.words() = replace(Regex("[_-]+"), " ").trim()
private fun tool(raw: String, context: StoryContext): Tool? {
    var name = raw.trim()
    if (name.isEmpty()) return null
    var server: String? = null
    prefix.matchEntire(name)?.let {
        server = it.groupValues[1]
        name = it.groupValues[2]
    }
    if (server == null) ownPrefix.matchEntire(name)?.groupValues?.get(1)?.takeIf { it in ownTools || it.startsWith("x_") }?.let {
        server = "zerohead"
        name = it
    }
    if (server == null || server == "zerohead") ownTools[name]?.let { return Tool(it) }
    if (server == "zerohead" && name.startsWith("x_")) {
        val target = name.removePrefix("x_")
        val slug = target.substringBefore("_")
        return Tool(ToolKind.CONNECTOR, context.connectors[slug] ?: capitalize(slug), target.substringAfter("_", "").words())
    }
    return server?.let { Tool(ToolKind.MCP, it.words(), name.words()) } ?: nativeTools[name.lowercase()]?.let(::Tool)
}

fun shortStoryPath(path: String, base: String? = null): String {
    val clean = path.trim().replace('\\', '/')
    val root = base?.trim()?.replace('\\', '/')?.trimEnd('/')
    if (!root.isNullOrEmpty() && clean.startsWith("$root/")) return clean.removePrefix("$root/")
    if (clean.startsWith('/') || Regex("^[A-Za-z]:/").containsMatchIn(clean)) {
        return clean.split('/').filter(String::isNotEmpty).let { if (it.size > 3) it.takeLast(3).joinToString("/") else clean }
    }
    return clean
}

private fun clipped(text: String, max: Int): String {
    if (text.length <= max) return text
    val cut = text.take(max)
    return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > max * 0.6 } ?: max).trimEnd() + "…"
}

private val shellWrapper = Regex("""^(?:\S*/)?(?:ba|z|da|k)?sh\s+-[a-z]*c\s+(['"])([\s\S]*)\1$""")
private fun commandText(value: String): String = shellWrapper.matchEntire(value.trim())?.groupValues?.get(2) ?: value.trim()
private val assignment = Regex("^[A-Za-z_][A-Za-z0-9_]*=")
private val secretOption = Regex("^--?(token|password|passwd|secret|api[-_]?key|apikey|auth|access[-_]?token|p)$", RegexOption.IGNORE_CASE)

private val wrappers = setOf("time", "sudo", "env", "nohup", "command", "exec")
private val valueOptions = setOf("--dir", "-C", "--filter", "-F", "--prefix", "--cwd", "--workspace", "-w")
private val testTools = setOf("pytest", "py.test", "vitest", "jest", "mocha", "rspec", "phpunit", "ava")

private fun commandSegments(command: String): List<List<String>> {
    val segments = mutableListOf<MutableList<String>>(mutableListOf())
    val word = StringBuilder()
    var quote: Char? = null
    fun endWord() {
        if (word.isNotEmpty()) segments.last().add(word.toString())
        word.clear()
    }
    for (ch in commandText(command)) when {
        quote != null -> if (ch == quote) quote = null else word.append(ch)
        ch == '\'' || ch == '"' -> quote = ch
        ch in listOf('&', '|', ';', '\n') -> {
            endWord()
            if (segments.last().isNotEmpty()) segments.add(mutableListOf())
        }
        ch.isWhitespace() -> endWord()
        else -> word.append(ch)
    }
    endWord()
    return segments.filter { it.isNotEmpty() }
}

private fun positional(words: List<String>): List<String> = buildList {
    var skip = false
    for (word in words) {
        if (!skip && !word.startsWith('-') && !word.startsWith('+')) add(word)
        skip = !skip && word in valueOptions
    }
}

private fun scriptKind(script: String?): String = when (script?.substringBefore(':')) {
    "test", "t" -> "tests"
    "build" -> "build"
    else -> "command"
}

private fun segmentKind(tokens: List<String>): String {
    val command = tokens.dropWhile { assignment.containsMatchIn(it) || it in wrappers }
    val name = command.firstOrNull()?.substringAfterLast('/').orEmpty()
    val rest = command.drop(1)
    val args = positional(rest)
    val first = args.firstOrNull()
    return when (name) {
        "cargo" -> when (first) { "test", "nextest", "t" -> "tests"; "build", "b" -> "build"; else -> "command" }
        "npm", "pnpm", "yarn", "bun" -> when (first) {
            "run", "run-script" -> scriptKind(args.getOrNull(1))
            "exec", "dlx" -> if (args.getOrNull(1) in testTools) "tests" else "command"
            else -> scriptKind(first)
        }
        "npx", "bunx", "pnpx" -> if (first in testTools) "tests" else "command"
        "python", "python3" -> if (rest.indexOf("-m").takeIf { it >= 0 }?.let { rest.getOrNull(it + 1) } in setOf("pytest", "unittest")) "tests" else "command"
        "go", "dotnet" -> when (first) { "test" -> "tests"; "build" -> "build"; else -> "command" }
        "mvn" -> when (first) { "test" -> "tests"; "package", "compile" -> "build"; else -> "command" }
        "gradle", "gradlew" -> when (first) { "test" -> "tests"; "build", "assemble" -> "build"; else -> "command" }
        "make" -> when (first) { null, "build", "all" -> "build"; "test", "check" -> "tests"; else -> "command" }
        "tsc" -> if ("--noEmit" in rest) "command" else "build"
        "vite", "webpack" -> if (name == "webpack" || first == "build") "build" else "command"
        "cmake" -> if ("--build" in rest) "build" else "command"
        else -> if (name in testTools) "tests" else "command"
    }
}

private fun commandClass(command: String): String {
    val kinds = commandSegments(command).map(::segmentKind)
    return when {
        "tests" in kinds -> "tests"
        "build" in kinds -> "build"
        else -> "command"
    }
}

private val secretHeader = Regex("""(^|["'=])([\w-]*(?:authorization|api[-_]?key|token|secret|password|cookie)[\w-]*):(?!//)(.*)$""", RegexOption.IGNORE_CASE)
private val authScheme = Regex("^(bearer|basic|digest|token)$", RegexOption.IGNORE_CASE)
private val scriptOption = Regex("^-([a-z]*c|command)$", RegexOption.IGNORE_CASE)
private val addressUser = Regex("""://[^\s/?#@]*@""")
private val addressSecret = Regex("""([?&][\w.-]*(?:token|key|secret|password|signature)[\w.-]*=)[^&\s"'#]+""", RegexOption.IGNORE_CASE)
private val userOptions = setOf("-u", "--user")

/** Programs whose `-p` is a password. Elsewhere it is a package, a port or a folder. */
private val passwordProgram = Regex("""^(?:.*/)?(mysql\w*|mariadb[\w-]*|sshpass|login)$""", RegexOption.IGNORE_CASE)
private val secretName = Regex("token|key|secret|passw|passphrase|auth|credential|cookie", RegexOption.IGNORE_CASE)

/** `"api_key": "abc"`, as a program prints it. */
private val secretField = Regex("""(["'][\w-]*(?:authorization|api[-_]?key|token|secret|password|cookie)[\w-]*["']\s*:\s*)(["'])(?:\\.|(?!\2).)*\2""", RegexOption.IGNORE_CASE)

private fun bareWord(word: String) = word.trim('"', '\'')
private fun assignsSecret(bare: String) =
    assignment.containsMatchIn(bare) || ('=' in bare && secretOption.matches(bare.substringBefore('=')))

/** The words of a command as a shell reads them: a quoted part keeps its spaces, and its quotes. */
private fun shellWords(command: String): List<String> = buildList {
    val word = StringBuilder()
    var quote: Char? = null
    var i = 0
    while (i < command.length) {
        val ch = command[i]
        if (ch == '\\' && quote != '\'' && i + 1 < command.length) {
            word.append(ch).append(command[i + 1])
            i += 1
        } else if (quote == null && ch.isWhitespace()) {
            if (word.isNotEmpty()) add(word.toString())
            word.clear()
        } else {
            if (ch == quote) quote = null else if (quote == null && (ch == '"' || ch == '\'')) quote = ch
            word.append(ch)
        }
        i += 1
    }
    if (word.isNotEmpty()) add(word.toString())
}

/** The words split at every space, except that the value of a secret stays in one piece. */
private fun secretWords(command: String): List<String> {
    val words = shellWords(command)
    return words.flatMapIndexed { i, word ->
        val before = bareWord(words.getOrElse(i - 1) { "" })
        val quote = word.first()
        when {
            word.none(Char::isWhitespace) || secretOption.matches(before) || before in userOptions -> listOf(word)
            // `sh -c 'TOKEN=abc run'`: a command inside this one.
            scriptOption.matches(before) && word.length > 1 && (quote == '"' || quote == '\'') && word.last() == quote ->
                secretWords(word.substring(1, word.length - 1)).toMutableList().apply {
                    if (isNotEmpty()) {
                        this[0] = "$quote${this[0]}"
                        this[lastIndex] = "${this[lastIndex]}$quote"
                    }
                }
            assignsSecret(bareWord(word)) -> listOf(word)
            else -> word.split(Regex("\\s+")).filter(String::isNotEmpty)
        }
    }
}

/** An address without its user, its password and the values of its secret parameters. */
private fun maskAddress(word: String): String =
    addressSecret.replace(addressUser.replace(word, "://…@")) { "${it.groupValues[1]}…" }

/**
 * The words of a command with what looks like a secret cut out, as `hideSecrets` in the web app:
 * every assigned value, and what follows a secret option, `Bearer`, a secret header or `-u name:`.
 */
private fun hideSecrets(command: String, raw: Boolean = false, hides: (String) -> Boolean = { true }): List<String> = buildList {
    val words = secretWords(command)
    fun takesPassword(at: Int) = words.take(at).any { passwordProgram.matches(bareWord(it)) }
    var i = 0
    while (i < words.size) {
        val word = words[i]
        val bare = bareWord(word)
        val next = words.getOrNull(i + 1)
        val header = secretHeader.find(bare)?.groupValues
        val option = secretOption.matches(bare) &&
            (!raw || !bare.equals("-p", ignoreCase = true) || (bare == "-p" && takesPassword(i)))
        i += 1
        if (assignsSecret(bare) && (!assignment.containsMatchIn(bare) || hides(bare.substringBefore('=')))) {
            add("${bare.substringBefore('=')}=…")
        } else if (header != null && header[3].isNotEmpty()) {
            add("${word.substringBefore("${header[2]}:")}${header[2]}:…")
        } else if (header != null || option || bare.equals("Bearer", ignoreCase = true)) {
            add(word)
            if (next == null) continue
            if (header != null && authScheme.matches(bareWord(next)) && i + 1 < words.size) {
                add(next)
                add("…")
                i += 2
            } else if (!option || !next.startsWith('-')) {
                add("…")
                i += 1
            }
        } else if (bare.length > 2 && bare.startsWith("-p") && takesPassword(i - 1)) {
            add("-p…")
        } else if (bare in userOptions && next != null && ':' in bareWord(next)) {
            add(word)
            add("${bareWord(next).substringBefore(':')}:…")
            i += 1
        } else {
            add(maskAddress(word))
        }
    }
}

/** A whole command for the raw log, as it was written unless something in it is hidden. */
private fun redactCommand(command: String): String {
    val shown = hideSecrets(command, raw = true)
    return if (shown == secretWords(command)) command else shown.joinToString(" ")
}

/**
 * What a program or the agent wrote, for the raw log. Unlike in a command, an assigned value is
 * hidden only when its name says it is a secret, because `exit_status=1` is what a reader looks for.
 */
private fun redactOutput(text: String): String = text.split('\n').joinToString("\n") { whole ->
    val line = secretField.replace(whole) { "${it.groupValues[1]}${it.groupValues[2]}…${it.groupValues[2]}" }
    val shown = hideSecrets(line, raw = true) { secretName.containsMatchIn(it) }
    if (shown == secretWords(line)) line else line.takeWhile(Char::isWhitespace) + shown.joinToString(" ")
}

private fun shortCommand(command: String): String {
    val shown = hideSecrets(commandText(command))
    return clipped(shown.take(4).joinToString(" ") + if (shown.size > 4) " …" else "", 48)
}

private sealed interface StoryItem
private data class Words(val entry: RunLogEntry, var text: String, var open: Boolean, var acted: Boolean = false) : StoryItem
private data class Call(val entry: RunLogEntry, val name: String, val tool: Tool, val detail: String, var ok: Boolean? = null) : StoryItem

private fun mergeWord(adapter: String?): String? = when (adapter) {
    "pi", "antigravity" -> ""
    "process" -> "\n"
    else -> if (adapter != null && canAskFirst(adapter)) "" else null
}

private fun say(call: Call, context: StoryContext, live: Boolean): String {
    val detail = call.detail.trim()
    fun verb(past: String, now: String) = if (live) now else past
    fun search(target: String) = "${verb("Searched", "Searching")} $target" + if (detail.isEmpty()) "" else " for ${clipped(detail, 48)}"
    fun page(action: String) = if (detail.isEmpty()) "$action a memory page" else {
        val title = context.pageTitles[detail] ?: capitalize(detail.substringAfterLast('/').removeSuffix(".md").words())
        "$action the memory page $title"
    }
    return when (call.tool.kind) {
        ToolKind.READ -> "${verb("Read", "Reading")} " + if (detail.isEmpty()) "a file" else shortStoryPath(detail, context.projectPath)
        ToolKind.CHANGE -> "${verb("Changed", "Changing")} " + if (detail.isEmpty()) "a file" else shortStoryPath(detail, context.projectPath)
        ToolKind.SEARCH -> search("the code")
        ToolKind.COMMAND -> when (commandClass(detail)) {
            "tests" -> verb("Ran the tests", "Running the tests")
            "build" -> verb("Built the project", "Building the project")
            else -> if (detail.isBlank()) verb("Ran a command", "Running a command") else "${verb("Ran", "Running")} ${shortCommand(detail)}"
        }
        ToolKind.WEB_FETCH -> "${verb("Read", "Reading")} " + if (detail.isEmpty()) "a web page" else "the web page ${detail.substringAfter("://", detail).substringBefore('/')}"
        ToolKind.WEB_SEARCH -> search("the web")
        ToolKind.HELPER -> verb("Started a helper", "Running a helper") + if (detail.isEmpty()) "" else ": ${clipped(detail, 80)}"
        ToolKind.MEMORY_READ -> page(verb("Read", "Reading"))
        ToolKind.MEMORY_WRITE -> page(verb("Wrote", "Writing"))
        ToolKind.MEMORY_SEARCH -> search("the memory")
        ToolKind.CHAT_SEARCH -> search("this conversation")
        ToolKind.REACT -> if (detail.isEmpty()) verb("Took an emoji away", "Taking an emoji away") else "${verb("Reacted", "Reacting")} with $detail"
        ToolKind.MEMORY_LIST -> verb("Looked through the memory pages", "Looking through the memory pages")
        ToolKind.TASK_GET -> verb("Read the task", "Reading the task")
        ToolKind.TASK_LIST -> verb("Looked at its tasks", "Looking at its tasks")
        ToolKind.TASK_COMMENT -> verb("Commented on the task", "Commenting on the task")
        ToolKind.TASK_STATUS -> "${verb("Set", "Setting")} the task to ${detail.words().ifEmpty { "a new status" }}"
        ToolKind.TASK_CREATE -> verb("Created the task", "Creating the task") + if (detail.isEmpty()) "" else ": ${clipped(detail, 80)}"
        ToolKind.GO_ON, ToolKind.TRY_AGAIN -> taskStep(call.tool.kind, detail)
        ToolKind.APPROVAL -> verb("Asked you to approve", "Asking you to approve") + if (detail.isEmpty()) "" else ": ${clipped(detail.trimEnd('.', '!', '?', '…'), 100)}"
        ToolKind.APPROVED -> verb("Ran the action you approved", "Running the action you approved")
        ToolKind.INSTRUCTIONS -> verb("Wrote its instructions", "Writing its instructions")
        ToolKind.HIRE -> verb("Asked you to hire an agent", "Asking you to hire an agent")
        ToolKind.DELETE -> verb("Asked you to delete an agent", "Asking you to delete an agent")
        ToolKind.CONNECTOR -> "${verb("Asked", "Asking")} ${call.tool.server}" + if (call.tool.words.isEmpty()) "" else " to ${call.tool.words}"
        ToolKind.MCP -> "${verb("Used", "Using")} ${call.tool.server}" + if (call.tool.words.isBlank()) "" else ": ${call.tool.words}"
    }
}

private fun taskStep(kind: ToolKind, detail: String) = (if (kind == ToolKind.GO_ON) "Goes on in the chat" else "Tries again") +
    if (detail.isBlank()) "" else ": ${clipped(detail.trim(), 100)}"

internal fun taskStep(name: String, detail: String): String? = tool(name, StoryContext())?.kind
    ?.takeIf { it == ToolKind.GO_ON || it == ToolKind.TRY_AGAIN }?.let { taskStep(it, detail) }

private fun files(call: Call, context: StoryContext): List<String> =
    call.detail.split(if (call.name.lowercase() == "file_change") ", " else "\u0000")
        .filter(String::isNotBlank).map { shortStoryPath(it, context.projectPath) }

private fun fold(calls: List<Call>, context: StoryContext): String {
    val byKind = calls.groupBy { listOf(it.tool.kind.name, it.tool.server, it.tool.words, if (it.tool.kind == ToolKind.COMMAND) commandClass(it.detail) else "") }
    fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
    val phrases = byKind.values.map { group ->
        val call = group.first()
        val n = group.size
        fun times(s: String) = s + if (n == 1) "" else " $n times"
        when (call.tool.kind) {
            ToolKind.READ, ToolKind.CHANGE -> {
                val size = group.flatMap { files(it, context) }.distinct().size + group.count { it.detail.isBlank() }
                (if (call.tool.kind == ToolKind.READ) "read" else "changed") to count(size.coerceAtLeast(1), "file", "files")
            }
            ToolKind.SEARCH -> "searched" to times("the code")
            ToolKind.WEB_SEARCH -> "searched" to times("the web")
            ToolKind.MEMORY_SEARCH -> "searched" to times("the memory")
            ToolKind.WEB_FETCH -> "read" to count(group.map { it.detail }.distinct().size, "web page", "web pages")
            ToolKind.HELPER -> "started" to count(n, "helper", "helpers")
            ToolKind.TASK_CREATE -> "created" to count(n, "task", "tasks")
            ToolKind.COMMAND -> when (commandClass(call.detail)) {
                "tests" -> "ran" to times("the tests")
                "build" -> "built" to times("the project")
                else -> "ran" to count(n, "command", "commands")
            }
            else -> {
                val text = say(call, context, false)
                text.substringBefore(' ').lowercase() to times(text.substringAfter(' ', ""))
            }
        }
    }
    val verbs = mutableListOf<Pair<String, MutableList<String>>>()
    for ((verb, detail) in phrases) {
        if (verbs.lastOrNull()?.first == verb) verbs.last().second.add(detail)
        else verbs.add(verb to mutableListOf(detail))
    }
    val oxford = verbs.size > 2 || (verbs.size == 2 && verbs.any { it.second.size > 1 })
    val text = verbs.mapIndexed { i, (verb, details) ->
        val prefix = if (i == 0) "" else if (i < verbs.lastIndex) ", " else if (oxford) ", and " else " and "
        val joined = details.mapIndexed { index, detail ->
            (if (index == 0) "" else if (index == details.lastIndex) " and " else ", ") + detail
        }.joinToString("")
        "$prefix$verb $joined"
    }.joinToString("")
    return asSentence(capitalize(text))
}

private fun isJson(text: String): Boolean =
    text.firstOrNull() in setOf('{', '[') && runCatching { Json.parseToJsonElement(text) }.isSuccess

fun describeRun(entries: List<RunLogEntry>, context: StoryContext = StoryContext(), live: Boolean = false, leaveApprovalOut: Boolean = false): RunStory {
    val items = mutableListOf<StoryItem>()
    val pending = mutableListOf<Call>()
    val merge = mergeWord(context.adapter)
    var end: JsonObject? = null
    for (entry in entries.sortedBy { it.seq }.distinctBy { it.seq }) {
        val event = entry.event
        val last = items.lastOrNull() as? Words
        val name = event.text("name").orEmpty()
        when (event.text("type")) {
            "text" -> {
                val text = event.text("text").orEmpty()
                if (merge != null && last?.open == true) last.text += merge + text else items.add(Words(entry, text, merge != null))
            }
            "tool_call" -> {
                last?.open = false
                last?.acted = true
                val recognized = tool(name, context) ?: continue
                if (leaveApprovalOut && recognized.kind == ToolKind.APPROVAL) continue
                val call = Call(entry, name, recognized, event.text("summary").orEmpty())
                items.add(call)
                pending.add(call)
            }
            "tool_result" -> {
                last?.open = false
                val ok = event.text("ok") == "true"
                val at = pending.indexOfFirst { it.name == name || name.isBlank() }
                if (at >= 0) pending.removeAt(at).ok = ok
                else {
                    val recognized = tool(name, context) ?: continue
                    if (!leaveApprovalOut || recognized.kind != ToolKind.APPROVAL) items.add(Call(entry, name, recognized, "", ok))
                }
            }
            "finished" -> { last?.open = false; end = event }
        }
    }

    val before = mutableListOf<StoryWork>()
    val passages = mutableListOf<StoryPassage>()
    val group = mutableListOf<Call>()
    val changed = mutableSetOf<String>()
    val read = mutableSetOf<String>()
    val written = mutableSetOf<String>()
    var work = before
    var lastWords: String? = null
    var lastStep: String? = null
    var liveStep: StoryStep? = null
    fun closeGroup() {
        if (group.isEmpty()) return
        work.add(StoryWork(fold(group, context), group.map { StoryStep(it.entry.seq, it.entry.at, asSentence(say(it, context, false))) }))
        group.clear()
    }
    for (item in items) when (item) {
        is Words -> {
            val text = item.text.trim()
            if (text.isBlank() || isJson(text)) continue
            closeGroup()
            work = mutableListOf()
            passages.add(StoryPassage(item.entry.seq, item.entry.at, text, work))
            lastWords = text.takeUnless { item.acted }
            lastStep = plainLine(text).ifEmpty { null }
        }
        is Call -> {
            val ok = item.ok
            val now = ok == null && live
            val sentence = say(item, context, now || ok == null)
            lastStep = when {
                ok == false -> asSentence(sentence) + " It did not work."
                ok == null && !live -> "Started " + asSentence(sentence.replaceFirstChar(Char::lowercase)) + " It did not finish."
                else -> asSentence(sentence)
            }
            val step = StoryStep(item.entry.seq, item.entry.at, lastStep, failed = ok == false, unfinished = ok == null)
            if (now) liveStep = step
            if (ok == true) {
                group.add(item)
                if (item.tool.kind == ToolKind.CHANGE) changed.addAll(files(item, context))
                if (item.tool.kind == ToolKind.MEMORY_READ && item.detail.isNotBlank()) read.add(item.detail.trim())
                if (item.tool.kind == ToolKind.MEMORY_WRITE && item.detail.isNotBlank()) written.add(item.detail.trim())
            } else {
                closeGroup()
                if (!now) work.add(StoryWork(step.text, listOf(step), failed = step.failed))
            }
        }
    }
    closeGroup()
    return RunStory(before, passages, liveStep, lastStep, lastWords, end?.text("result_text"), end?.text("outcome"), end?.text("error"),
        changed.toList(), read.toList(), written.toList())
}

fun latestStep(entries: List<RunLogEntry>, context: StoryContext = StoryContext()): String {
    val story = describeRun(entries, context, live = true)
    return story.pending?.text ?: story.lastStep ?: "Working"
}

fun spanWords(from: Long, to: Long): String {
    val seconds = ((to - from) / 1000.0).roundToLong().coerceAtLeast(1)
    if (seconds < 60) return "$seconds s"
    val minutes = seconds / 60
    if (minutes < 60) return "$minutes min"
    val hours = minutes / 60
    return if (minutes % 60 == 0L) "$hours h" else "$hours h ${minutes % 60} min"
}

fun runAnswer(run: Run, story: RunStory): String? =
    (story.result ?: run.resultText)?.trim()?.takeIf(String::isNotBlank) ?: story.lastWords

data class RawRunLine(val seq: Long, val at: Long, val name: String, var text: String, var outcome: String? = null, var result: String? = null, var took: Long? = null)
data class RawRun(val lines: List<RawRunLine>, val pid: String?, val session: String?, val windows: List<JsonObject>)

fun rawLines(entries: List<RunLogEntry>, context: StoryContext = StoryContext(), live: Boolean = false): RawRun {
    val lines = mutableListOf<RawRunLine>()
    val waiting = mutableListOf<RawRunLine>()
    val windows = mutableMapOf<String, JsonObject>()
    var pid: String? = null
    var session: String? = null
    var open: RawRunLine? = null
    val merge = mergeWord(context.adapter)
    for (entry in entries.sortedBy { it.seq }.distinctBy { it.seq }) {
        val event = entry.event
        val type = event.text("type")
        if (type != "text") open = null
        val name = event.text("name").orEmpty().removePrefix("mcp__zerohead__")
        val summary = event.text("summary").orEmpty().trim()
        when (type) {
            "started" -> pid = event.text("pid")
            "session" -> session = event.text("id")
            "usage_window" -> event.text("label")?.let { windows[it] = event }
            "text" -> {
                val text = event.text("text").orEmpty()
                if (open != null && merge != null) open.text += merge + text
                else {
                    open = RawRunLine(entry.seq, entry.at, "", text)
                    lines.add(open)
                }
            }
            "tool_call" -> {
                val callTool = tool(name, context)
                val text = if (summary == "{}") "" else if (callTool?.kind in listOf(ToolKind.READ, ToolKind.CHANGE)) {
                    files(Call(entry, name, checkNotNull(callTool), summary), context).joinToString(", ")
                } else summary
                val call = RawRunLine(entry.seq, entry.at, name, text, if (live) "going" else "unanswered")
                waiting.add(call)
                lines.add(call)
            }
            "tool_result" -> {
                val index = waiting.indexOfFirst { it.name == name || name.isEmpty() }
                val row = if (index >= 0) waiting.removeAt(index).also { it.took = entry.at - it.at }
                else RawRunLine(entry.seq, entry.at, name, "").also(lines::add)
                row.outcome = if (event.text("ok") == "true") "ok" else "failed"
                row.result = summary.takeIf { it.isNotBlank() && !it.equals("ok", true) }
            }
            "stderr" -> lines.add(RawRunLine(entry.seq, entry.at, "stderr", event.text("line").orEmpty()))
            "finished" -> lines.add(RawRunLine(entry.seq, entry.at, "finished", listOfNotNull(
                event.text("outcome")?.words(), event.text("exit_code")?.let { "exit $it" }).joinToString(", ")))
        }
    }
    // Last, because Pi's words come in pieces and a secret can be cut between two.
    for (line in lines) {
        val command = line.outcome != null && tool(line.name, context)?.kind == ToolKind.COMMAND
        line.text = if (command) redactCommand(line.text) else redactOutput(line.text)
        line.result = line.result?.let(::redactOutput)
    }
    return RawRun(lines, pid, session, windows.values.toList())
}

data class AnswerAsks(val asks: List<String>, val rest: String, val question: String?)
private val askHeading = Regex("\\b(needs? from you|asks?|to do|questions?)\\b", RegexOption.IGNORE_CASE)
private val listItem = Regex("""^\s{0,3}(?:[-*+]|\d{1,3}[.)])\s+(.*)$""")
private val headings = listOf(
    Regex("""^\s{0,3}#{1,6}\s+(.+?)\s*#*\s*$"""),
    Regex("""^\s{0,3}(?:\*\*|__)(.+?)(?:\*\*|__)\s*:?\s*$"""),
    Regex("""^\s{0,3}(?:\*\*|__)([^*_]+?):?(?:\*\*|__):?\s+(\S.*)$"""),
)

fun needsFromYou(text: String): AnswerAsks? {
    val lines = text.lines()
    for ((index, line) in lines.withIndex()) {
        val heading = headings.firstNotNullOfOrNull { it.matchEntire(line) } ?: continue
        if (!askHeading.containsMatchIn(heading.groupValues[1])) continue
        var at = index + 1
        while (at < lines.size && lines[at].isBlank()) at++
        val tasks = mutableListOf<String>()
        while (at < lines.size) {
            val item = listItem.matchEntire(lines[at])
            if (item != null) tasks.add(item.groupValues[1].trim())
            else if (tasks.isNotEmpty() && Regex("^\\s{2,}\\S").containsMatchIn(lines[at])) tasks[tasks.lastIndex] += "\n${lines[at].trim()}"
            else if (tasks.isNotEmpty() && lines[at].isBlank()) {
                val next = (at + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }
                if (next == null || !listItem.matches(lines[next])) break
                at = next
                continue
            } else break
            at++
        }
        if (tasks.isNotEmpty()) return AnswerAsks(tasks, (lines.take(index) + lines.drop(at)).joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n").trim(), heading.groupValues.getOrNull(2)?.trim())
    }
    return null
}

data class RoundAnswer(val text: String, val by: String, val at: Long)
data class TaskRound(val at: Long, val asker: String?, val request: String, val runs: List<Run>, val comments: List<TaskComment>)

fun taskRounds(task: Task, comments: List<TaskComment>, approvals: List<Approval>, runs: List<Run>, nameOf: (String) -> String): List<TaskRound> {
    data class Opener(val at: Long, val name: String?, val words: String)
    val initial = Opener(task.createdAt, task.createdBy.takeUnless { it == "system" }?.let { actorWords(it, nameOf) },
        task.description.trim().ifEmpty { task.title })
    val openers = (listOf(initial) + comments.filter { it.author == "user" && it.body.isNotBlank() }
        .map { Opener(it.createdAt, "You", it.body.trim()) } +
        approvals.mapNotNull { approval ->
            val decided = approval.decidedAt ?: return@mapNotNull null
            if (approval.status == "pending") return@mapNotNull null
            val how = if (approval.status == "approved") "approved" else if (approval.status == "rejected") "declined" else "decided"
            Opener(decided, null, "You $how: ${approval.title.trim().trimEnd('.', '!', '?')}")
        }).sortedBy { it.at }
    val ordered = runs.sortedBy { it.createdAt }
    val groups = mutableListOf<TaskRound>()
    for (opener in openers) {
        val before = groups.lastOrNull()
        if (before != null && ordered.none { it.createdAt >= before.at && it.createdAt < opener.at }) {
            groups[groups.lastIndex] = before.copy(request = "${before.request}\n\n${opener.words}")
        } else {
            groups.add(TaskRound(opener.at, opener.name, opener.words, emptyList(), emptyList()))
        }
    }
    fun groupAt(at: Long) = groups.indexOfLast { it.at <= at }.coerceAtLeast(0)
    for (run in ordered) {
        val index = groupAt(run.createdAt)
        groups[index] = groups[index].copy(runs = groups[index].runs + run)
    }
    for (comment in comments.sortedBy { it.createdAt }) {
        if (comment.author == "user" || comment.body.isBlank()) continue
        if (comment.author == "system" && Regex("^Run (failed|timed out): ").containsMatchIn(comment.body)) continue
        val writer = ordered.lastOrNull {
            val start = it.startedAt
            start != null && start <= comment.createdAt && comment.createdAt <= (it.finishedAt ?: Long.MAX_VALUE)
        }
        val index = groupAt(if (comment.author != "system" && writer != null) writer.createdAt else comment.createdAt)
        groups[index] = groups[index].copy(comments = groups[index].comments + comment)
    }
    return groups
}

fun roundAnswer(round: TaskRound, logs: Map<String, RunStory>, nameOf: (String) -> String): RoundAnswer? {
    round.comments.lastOrNull { it.author.startsWith("agent:") }?.let {
        return RoundAnswer(it.body.trim(), actorWords(it.author, nameOf), it.createdAt)
    }
    for (run in round.runs.asReversed()) {
        if (run.status in setOf("queued", "running")) continue
        val answer = logs[run.id]?.let { runAnswer(run, it) } ?: run.resultText?.trim()
        if (!answer.isNullOrBlank()) return RoundAnswer(answer, nameOf(run.agentId), run.finishedAt ?: run.updatedAt)
    }
    return null
}
