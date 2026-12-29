package app.zerohead.mobile.screens.team

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

private class SecretEditorRow(val id: Int, name: String, val saved: Boolean) {
    var name by mutableStateOf(name)
    var replacing by mutableStateOf(false)
    val secret = TextFieldState()
    fun clear() = secret.edit { replace(0, length, "") }
    fun draft() = SecretDraft(id, name, saved, replacing, secret.text.toString())
}

@Composable
internal fun SecretListEditor(
    here: Here, agent: Agent, spec: SecretSpec, config: JsonObject, close: () -> Unit, save: suspend (JsonObject) -> Unit,
) {
    val original = savedToolSettings(agent.adapter, config)
    val names = (original[spec.key] as? JsonObject)?.keys.orEmpty()
    val rows = remember { mutableStateListOf<SecretEditorRow>().apply { names.forEachIndexed { index, name -> add(SecretEditorRow(index, name, true)) } } }
    var next by remember { mutableIntStateOf(names.size) }
    var problem by remember { mutableStateOf<String?>(null) }
    val work = rememberWork { "Could not save ${spec.label.lowercase()}. Look at the current settings and try again." }
    val closeAndClear = { rows.forEach { it.clear() }; close() }
    fun commit() {
        if (work.busy) return
        when (val result = secretRows(rows.map { it.draft() }, spec)) {
            is SecretResult.Invalid -> problem = result.message
            is SecretResult.Ready -> {
                val payload = buildJsonObject {
                    original.forEach { (key, value) -> if (key != spec.key) put(key, value) }
                    if (result.values.isNotEmpty()) put(spec.key, result.values)
                }
                if (payload == original) closeAndClear() else {
                    problem = null
                    rows.forEach { it.clear() }
                    work.run {
                        val fresh = here.api.agents.get(agent.id)
                        val freshConfig = fresh.adapterConfig as? JsonObject ?: JsonObject(emptyMap())
                        if (fresh.adapter != agent.adapter || savedToolSettings(fresh.adapter, freshConfig) != original) {
                            problem = "These settings changed in the meantime. Close this editor and look at them again."
                        } else {
                            save(agentPatch("adapter_config", payload))
                            closeAndClear()
                        }
                    }
                }
            }
        }
    }
    Sheet(spec.label, closeAndClear, lead = spec.hint, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = closeAndClear) },
        main = { MainButton("Save", enabled = !work.busy, onClick = { commit() }) },
    ) {
        for (row in rows) key(row.id) {
            if (row.saved) Text("${row.name} set")
            else Field(spec.nameLabel) {
                Input(row.name, { row.name = it }, spec.nameLabel, placeholder = spec.namePlaceholder, enabled = !work.busy, mono = true)
            }
            if (!row.saved || row.replacing) {
                Field("Value") { PasswordInput(row.secret, "Value for ${row.name.ifBlank { spec.nameLabel.lowercase() }}", enabled = !work.busy, onGo = { commit() }) }
                if (row.secret.text.isNotEmpty() && row.secret.text.length < 8) Note("A value this short cannot be hidden from what the agent prints.")
            }
            Actions {
                if (row.saved) PlainButton(if (row.replacing) "Cancel replacement" else "Replace", enabled = !work.busy) {
                    row.replacing = !row.replacing
                    row.clear()
                }
                PlainButton(if (row.name.isBlank()) "Remove row" else "Remove ${row.name}", enabled = !work.busy) {
                    row.clear()
                    rows.remove(row)
                }
            }
            Hairline()
        }
        OutlineButton(spec.addLabel, enabled = !work.busy) { rows += SecretEditorRow(next++, "", false) }
    }
}
