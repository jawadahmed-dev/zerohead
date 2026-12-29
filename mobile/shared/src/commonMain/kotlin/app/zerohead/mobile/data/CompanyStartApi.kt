package app.zerohead.mobile.data

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.model.ImportPreview
import app.zerohead.mobile.model.TemplateSummary
import kotlinx.serialization.json.*

val Computer.start get() = CompanyStartApi(this)

sealed interface CompanyBundle {
    data class Template(val id: String) : CompanyBundle
    class Archive(val name: String, val base64: String) : CompanyBundle

    /** A file the computer reads itself, for an app that runs on it. */
    class File(val path: String) : CompanyBundle
}

data class CompanyMapping(val default: String? = null, val agents: Map<String, String> = emptyMap())

class CompanyStartApi internal constructor(private val computer: Computer) {
    suspend fun create(name: String): Company = computer.change("companies.create") { put("name", name) }.field("company")

    suspend fun templates(): List<TemplateSummary> = computer.read("templates.list").field("templates")

    suspend fun preview(bundle: CompanyBundle, mapping: CompanyMapping): ImportPreview = computer.read("companies.import_preview") {
        source(bundle, mapping)
    }.whole()

    suspend fun import(bundle: CompanyBundle, mapping: CompanyMapping, name: String, introduce: Boolean): Company =
        computer.change("companies.import") {
            source(bundle, mapping)
            if (name.isNotBlank()) put("name", name.trim())
            put("introduce_on_resume", introduce)
        }.field("company")

    suspend fun createBot(company: String, name: String, what: String, harness: String): Agent {
        val line = what.lineSequence().first().trim()
        val title = line.takeCodePoints(200)
        return computer.company(company).change("agents.create") {
            put("name", name)
            put("title", title)
            put("adapter", harness)
            put("introduce", true)
            if (what != line || line != title) put("instructions", what)
        }.field("agent")
    }

    private fun JsonObjectBuilder.source(bundle: CompanyBundle, mapping: CompanyMapping) {
        putJsonObject("source") {
            when (bundle) {
                is CompanyBundle.Template -> {
                    put("kind", "template")
                    put("template_id", bundle.id)
                }
                is CompanyBundle.File -> {
                    put("kind", "path")
                    put("path", bundle.path)
                }
                is CompanyBundle.Archive -> {
                    put("kind", "archive_base64")
                    put("data", bundle.base64)
                }
            }
        }
        putJsonObject("mapping") {
            mapping.default?.let { put("default_adapter", it) }
            put("adapter_map", JsonArray(emptyList()))
            putJsonArray("agent_overrides") {
                mapping.agents.forEach { (agent, adapter) -> addJsonObject { put("agent_slug", agent); put("adapter", adapter) } }
            }
        }
    }
}

internal fun String.takeCodePoints(limit: Int): String {
    var index = 0
    repeat(limit) {
        if (index >= length) return this
        index += if (this[index].isHighSurrogate() && getOrNull(index + 1)?.isLowSurrogate() == true) 2 else 1
    }
    return substring(0, index)
}
