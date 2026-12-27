package app.zerohead.mobile.lib

import kotlinx.serialization.json.*

private val retiredSettings = listOf("max_turns", "inherit_user_mcp", "inherit_user_settings")
internal const val OTHER_TOOL_CHOICE = "__other__"
internal val secretMarker = buildJsonObject { put("set", true) }

internal fun JsonObject.setting(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it != JsonNull }?.content.orEmpty()

/** Parenthesized rules may contain spaces and commas. An unfinished opening bracket is literal. */
internal fun splitTicks(text: String): List<String> {
    fun closes(index: Int): Boolean {
        var depth = 0
        for (char in text.drop(index)) {
            if (char == '(') depth++
            if (char == ')' && --depth == 0) return true
        }
        return false
    }
    val items = mutableListOf<String>()
    val item = StringBuilder()
    var depth = 0
    for ((index, char) in text.withIndex()) {
        if (char == '(' && (depth > 0 || closes(index))) depth++
        if (char == ')') depth = (depth - 1).coerceAtLeast(0)
        if (depth == 0 && (char == ',' || char.isWhitespace())) {
            if (item.isNotEmpty()) items += item.toString()
            item.clear()
        } else item.append(char)
    }
    if (item.isNotEmpty()) items += item.toString()
    return items.distinct()
}

internal fun ruleProblem(text: String): String? {
    var depth = 0
    for (char in text) {
        if (char == '(') depth++
        if (char == ')' && --depth < 0) break
    }
    return if (depth == 0) null else "The brackets in this do not match. Every ( needs its )."
}

internal fun shownToolSettings(kind: String, config: JsonObject, canBlockTools: Boolean = true, canModelCatalog: Boolean = true): List<ToolSetting> =
    toolSpecs[kind]?.fields.orEmpty().mapNotNull { field ->
        when {
            field.key == "effort" && !canModelCatalog -> if (kind == "pi") ToolSetting(
                "thinking", "Thinking level", "How much Pi thinks before answering. Leave at Default for Pi's own default.", "select",
                listOf("off", "minimal", "low", "medium", "high", "xhigh", "max").associateWith { it },
            ) else null
            kind == "claude_code" && field.key == "disallowed_tools" && !canBlockTools -> null
            kind == "claude_code" && field.key == "allowed_tools" &&
                config.setting("permission_mode") in listOf("", "bypassPermissions") && config.setting("allowed_tools").isEmpty() -> null
            else -> field
        }
    }

/** Adapter config is replaced as a whole. Only known settings and masked secret values go back. */
internal fun savedToolSettings(kind: String, config: JsonObject): JsonObject = buildJsonObject {
    val spec = toolSpecs[kind] ?: return@buildJsonObject
    val keys = spec.fields.map { it.key } + if (kind == "claude_code") retiredSettings else emptyList()
    for (key in keys) {
        val value = config[key] as? JsonPrimitive ?: continue
        if (value != JsonNull && value.content.isNotEmpty()) put(key, value)
    }
    if (kind == "pi" && config.setting("effort").isEmpty() && config.setting("thinking").isNotEmpty()) put("thinking", config.setting("thinking"))
    val secrets = (config[spec.secrets.key] as? JsonObject).orEmpty()
    if (secrets.isNotEmpty()) put(spec.secrets.key, JsonObject(secrets.keys.associateWith { secretMarker }))
}

internal fun slugProblem(slug: String): String? = when {
    slug.isEmpty() -> "Name a model, such as anthropic/claude-sonnet-4-5."
    slug.any { it.isWhitespace() || it.isISOControl() } -> "A model name has no spaces."
    slug.startsWith('-') -> "A model name cannot start with -."
    slug.indexOf('/') !in 1 until slug.lastIndex -> "A model name looks like vendor/model, such as anthropic/claude-sonnet-4-5."
    else -> null
}

internal fun toolSettingProblem(kind: String, field: ToolSetting, value: String, saved: JsonObject): String? {
    val text = value.trim()
    val next = saved.toMutableMap()
    if (text.isEmpty()) next.remove(field.key) else next[field.key] = JsonPrimitive(text)
    if (text.encodeToByteArray().size > 4096) return "${field.label} is too long."
    if (field.required && text.isBlank()) return "${field.label} is required."
    if (field.key == "url" && !Regex("https?://\\S+", RegexOption.IGNORE_CASE).matches(text)) return "An address starts with http:// or https://."
    if (field.key == "model" && kind in listOf("cursor", "antigravity") && (text.startsWith('-') || text.any(Char::isISOControl))) {
        return "A model name cannot start with - and is on one line."
    }
    val provider = (next["provider"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val model = (next["model"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (kind == "pi" && provider != null && model == null) return if (field.key == "provider") {
        "A provider needs a model as well. Choose the Model first."
    } else "A provider is set, and a provider needs a model. To use Pi's default model, set Provider to Not set first."
    val slug = when {
        kind == "pi" && provider == "openrouter" -> model.orEmpty()
        (kind == "pi" && provider == null || kind == "opencode") && model?.startsWith("openrouter/") == true -> model.removePrefix("openrouter/")
        else -> return null
    }
    return slugProblem(slug)?.let { "On OpenRouter, " + it.replaceFirstChar(Char::lowercase) }
}

internal fun agentRefusal(message: String): String {
    val match = Regex("^adapter_config(?:\\.(\\w+))?(?:\\.(.+?))?: (.+)$", RegexOption.DOT_MATCHES_ALL).matchEntire(message) ?: return message
    val (_, key, name, reason) = match.groupValues
    val label = if (key == "thinking") "Effort" else toolSpecs.values.firstNotNullOfOrNull { spec ->
        spec.fields.find { it.key == key }?.label ?: spec.secrets.takeIf { it.key == key }?.label
    }
    val words = reason.replace("`", "")
    if (label == null) return capitalize(asSentence(words))
    if (words.startsWith("required")) return "$label is required."
    val subject = if (name.isEmpty()) label else "$label, $name"
    val join = if (Regex("^(must|is|needs)\\b").containsMatchIn(words)) " " else ": "
    return asSentence(subject + join + words)
}

internal data class SecretDraft(val id: Int, val name: String, val saved: Boolean, val replacing: Boolean = false, val value: String = "")

internal sealed interface SecretResult {
    data class Ready(val values: JsonObject) : SecretResult
    data class Invalid(val message: String) : SecretResult
}

internal fun secretRows(rows: List<SecretDraft>, spec: SecretSpec): SecretResult {
    val values = linkedMapOf<String, JsonElement>()
    val lowered = mutableMapOf<String, String>()
    for (row in rows) {
        val name = row.name.trim()
        if (!row.saved && name.isEmpty() && row.value.isEmpty()) continue
        if (name.isEmpty()) return SecretResult.Invalid("${spec.label}: every value needs a name.")
        if (name in values) return SecretResult.Invalid("${spec.label}: “$name” is listed twice.")
        if (spec.key == "headers") {
            val first = lowered.put(name.lowercase(), name)
            if (first != null) return SecretResult.Invalid("${spec.label}: “$first” and “$name” are the same header; names are not case-sensitive.")
        }
        values[name] = when {
            row.saved && !row.replacing -> secretMarker
            row.value.isNotEmpty() -> JsonPrimitive(row.value)
            row.saved -> return SecretResult.Invalid("${spec.label}: type the new value for $name, or cancel the replacement.")
            else -> return SecretResult.Invalid("${spec.label}: $name needs a value.")
        }
    }
    return SecretResult.Ready(JsonObject(values))
}
