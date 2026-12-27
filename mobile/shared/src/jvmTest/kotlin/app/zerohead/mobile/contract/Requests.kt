package app.zerohead.mobile.contract

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap

private class Param(val optional: Boolean, val words: Set<String>?)

private val paramsOf: Map<String, String> by lazy {
    Regex("\"([a-z_]+\\.[a-z_]+)\": MethodDef<(\\w+),").findAll(wireType("Methods")).associate { it.groupValues[1] to it.groupValues[2] }
}

private val shapes = ConcurrentHashMap<String, Map<String, Param>>()

/** The words a type allows, or null when it is not only words. */
private fun wordsOf(type: String): Set<String>? {
    if (!Regex("[A-Z]\\w*").matches(type)) return null
    val union = runCatching { wireType(type) }.getOrNull()?.let { Regex("export type $type = ([^;]+);").find(it)?.groupValues?.get(1)?.trim() } ?: return null
    if (!Regex("(\"[^\"]*\"\\s*\\|?\\s*)+").matches(union)) return null
    return Regex("\"([^\"]*)\"").findAll(union).map { it.groupValues[1] }.toSet()
}

/** The fields of a plain object type. A union or a nested object is left alone. */
private fun shape(type: String): Map<String, Param> = shapes.getOrPut(type) {
    val body = Regex("export type $type = \\{([^{}]*)\\};").find(wireType(type))?.groupValues?.get(1) ?: return@getOrPut emptyMap()
    Regex("(\\w+)(\\??): ([^,]+),").findAll(body).associate {
        val wire = it.groupValues[3].replace(Regex("\\|\\s*null"), "").trim()
        it.groupValues[1] to Param(it.groupValues[2] == "?", wordsOf(wire))
    }
}

/**
 * Why the computer would refuse this request, by the types generated from Rust, or null. It looks at
 * what is missing and at words that are none of those a field takes.
 */
internal fun refusal(method: String, params: JsonObject): String? {
    val known = shape(paramsOf[method] ?: return null)
    for ((name, param) in known) {
        val value = params[name]
        if (value == null) {
            if (!param.optional) return "$method: missing field `$name`"
        } else if (param.words != null && value is JsonPrimitive && value != JsonNull && value.content !in param.words) {
            return "$method: `$name` cannot be `${value.content}`, only ${param.words}"
        }
    }
    return null
}
