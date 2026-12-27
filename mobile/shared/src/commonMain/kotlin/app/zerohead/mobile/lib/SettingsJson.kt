package app.zerohead.mobile.lib

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.word(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.flag(name: String, default: Boolean = false): Boolean = (get(name) as? JsonPrimitive)?.booleanOrNull ?: default
internal fun JsonObject.number(name: String): Int? = (get(name) as? JsonPrimitive)?.intOrNull
internal fun JsonObject.millis(name: String): Long? = (get(name) as? JsonPrimitive)?.longOrNull
internal fun JsonObject.objectAt(name: String): JsonObject? = get(name) as? JsonObject

internal fun JsonObject.objects(name: String): List<JsonObject> =
    (get(name) as? kotlinx.serialization.json.JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

internal fun JsonObject.words(name: String): List<String> =
    (get(name) as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
