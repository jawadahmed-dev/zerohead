@file:OptIn(ExperimentalSerializationApi::class)

package app.zerohead.mobile.contract

import app.zerohead.mobile.repo
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlin.test.Test
import kotlin.test.assertTrue

private val generated = repo.resolve("web/src/api/generated")

/** A generated TypeScript type without its comments. */
internal fun wireType(name: String): String = generated.resolve("$name.ts").readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")

/**
 * What a group's models say by hand, against the types generated from Rust. Each group has one of these
 * beside its models: `class TasksContract : Contract("Task" to Task.serializer())`, with the name the
 * type has there. `EveryModelTest` fails for a model that is in none of them.
 */
abstract class Contract(private vararg val models: Pair<String, KSerializer<*>>) {
    @Test
    fun everyFieldIsOneTheComputerSends() {
        for ((name, serializer) in models) {
            val text = wireType(name)
            val descriptor = serializer.descriptor
            descriptor.elementNames.forEachIndexed { index, field ->
                val all = Regex("(?<![\\w\"])\"?$field\"?(\\??): ([^,;}]*)").findAll(text).toList()
                assertTrue(all.isNotEmpty(), "$name.$field is not in $name.ts")
                // A union can have a field in some of its forms only, and a type can say `null`.
                val forms = Regex("\\}\\s*\\|\\s*\\{").findAll(text).count() + 1
                val required = all.size >= forms && all.all { it.groupValues[1].isEmpty() && "null" !in it.groupValues[2] }
                assertTrue(required || descriptor.isElementOptional(index), "$name.$field can be missing")
                val kind = descriptor.getElementDescriptor(index).kind
                for (found in all) {
                    val wire = found.groupValues[2].replace(Regex("\\|?\\s*null\\s*\\|?"), "").trim()
                    val fits = when {
                        wire == "number" || wire == "bigint" -> kind == PrimitiveKind.LONG || kind == PrimitiveKind.INT || kind == PrimitiveKind.DOUBLE
                        wire == "boolean" -> kind == PrimitiveKind.BOOLEAN
                        wire == "string" -> kind == PrimitiveKind.STRING
                        wire.startsWith("Array<") -> kind == StructureKind.LIST
                        else -> true
                    }
                    assertTrue(fits, "$name.$field is $wire there and $kind here")
                }
            }
        }
    }
}
