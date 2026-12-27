package app.zerohead.mobile.lib

import kotlinx.serialization.json.*

internal data class TriggerField(val name: String, val label: String, val hint: String, val kind: String, val required: Boolean, val initial: String)

internal fun triggerFields(schema: JsonObject): List<TriggerField> {
    val nested = schema["properties"] as? JsonObject
    val required = (schema["required"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    val fields = nested ?: schema.takeIf {
        it.isNotEmpty() && it.values.all { value -> value is JsonObject } &&
            it.keys.any { key -> key !in setOf("additionalProperties", "items", "patternProperties", "\$defs", "definitions") }
    }.orEmpty()
    return fields.mapNotNull { (name, raw) ->
        val definition = raw as? JsonObject ?: return@mapNotNull null
        val value = definition["default"]
        val initial = if (value is JsonArray) value.joinToString(", ") { (it as? JsonPrimitive)?.content ?: it.toString() }
            else (value as? JsonPrimitive)?.contentOrNull.orEmpty()
        TriggerField(
            name,
            (definition["title"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: name,
            (definition["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            (definition["type"] as? JsonPrimitive)?.contentOrNull ?: "string",
            name in required || nested == null && (definition["required"] as? JsonPrimitive)?.booleanOrNull == true,
            initial,
        )
    }.sortedByDescending { it.required }
}

internal fun buildTriggerFields(fields: List<TriggerField>, values: Map<String, String>): JsonObject = buildJsonObject {
    fields.forEach { field ->
        val text = (values[field.name] ?: field.initial).trim()
        if (text.isBlank()) require(!field.required) { "Fill in: ${field.label}." }
        else put(field.name, when (field.kind) {
            "integer", "number" -> JsonPrimitive(text.toLongOrNull() ?: requireNotNull(text.toDoubleOrNull()?.takeIf { it.isFinite() }) { "Enter a number for ${field.label}." })
            "boolean" -> JsonPrimitive(text == "true")
            "array" -> JsonArray(text.split(',').map(String::trim).filter(String::isNotEmpty).map(::JsonPrimitive))
            else -> JsonPrimitive(text)
        })
    }
}

internal fun triggerCap(text: String) = text.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in 0..60 }
