package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.IntegrationSettingsChanges
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.integrations
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds

private val voiceModes = mapOf("off" to "Off", "local" to "Local (whisper-cli)", "api" to "API (OpenAI-compatible HTTPS)")

@Composable
internal fun VoiceCard(here: Here) {
    val status = rememberLive(here.computer, "settings-voice", IntegrationSettingsChanges::voice, every = 10.seconds) { here.computer.integrations.voice() }
    val mayChange = here.levels.hasRemoteSettings
    SettingsCard("Voice", Lucide.Mic, head = {
        if (mayChange && status.value != null) PlainButton("Re-check", icon = Lucide.RefreshCw, onClick = status::refresh)
    }) {
        Loaded(status, "Checking voice settings…") { current ->
            if (mayChange) VoiceForm(here, status, current)
            else {
                Text(voiceModes[current.word("mode")] ?: current.word("mode").orEmpty())
                VoiceDiagnostics(current)
                if (current.word("mode") == "api") Note(if (current.flag("api_key_set")) "Key saved" else "No key saved")
                current.objectAt("install")?.takeIf { it.word("phase") == "running" }?.let { VoiceProgress(it) }
                Note(ON_THE_COMPUTER)
            }
        }
    }
}

@Composable
private fun VoiceForm(here: Here, status: Live<JsonObject>, current: JsonObject) {
    val api = here.computer.integrations
    val work = rememberWork()
    val installWork = rememberWork()
    val cancelWork = rememberWork()
    val secret = remember(here.computer) { TextFieldState() }
    var chosenMode by remember(current.word("mode")) { mutableStateOf<String?>(null) }
    var path by remember(current.word("whisper_path")) { mutableStateOf(current.word("whisper_path").orEmpty()) }
    var model by remember(current.word("whisper_model_path")) { mutableStateOf(current.word("whisper_model_path").orEmpty()) }
    var url by remember(current.word("api_url")) { mutableStateOf(current.word("api_url").orEmpty()) }
    var preset by remember { mutableStateOf("base") }
    var replace by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val mode = chosenMode ?: current.word("mode") ?: "off"
    val install = current.objectAt("install")
    val phase = install?.word("phase")
    val installing = phase == "running" || installWork.busy
    val dirty = mode != current.word("mode") || secret.text.isNotBlank() ||
        path.trim() != current.word("whisper_path").orEmpty() || model.trim() != current.word("whisper_model_path").orEmpty() ||
        url.trim() != current.word("api_url").orEmpty()
    val save: (Boolean) -> Unit = { clear ->
        if (!work.busy) {
            val typed = secret.text.toString().trim()
            secret.edit { replace(0, length, "") }
            work.run {
                notice = null
                status.value = api.saveVoice {
                    if (clear) put("clear_api_key", true)
                    else {
                        put("mode", mode)
                        if (mode == "local") {
                            put("whisper_path", path.trim().ifEmpty { null })
                            put("whisper_model_path", model.trim().ifEmpty { null })
                        }
                        if (mode == "api") {
                            put("provider", "openai_compatible")
                            put("api_url", url.trim().ifEmpty { null })
                            if (typed.isNotEmpty()) put("api_key", typed)
                        }
                    }
                }
                if (!clear) chosenMode = null
                replace = false
                notice = if (clear) "Key cleared." else "Voice settings saved."
            }
        }
    }
    Note("Transcription for voice dictation, Quick Capture and chat voice notes")
    voiceModes.forEach { (id, label) ->
        Choice(label, null, mode == id, !work.busy) {
            chosenMode = id
            path = current.word("whisper_path").orEmpty()
            model = current.word("whisper_model_path").orEmpty()
            url = current.word("api_url").orEmpty()
            secret.edit { replace(0, length, "") }
            replace = false
            notice = null
        }
    }
    if (mode == "local") {
        VoiceDiagnostics(current)
        val support = current.objectAt("binary_install")
        val presets = current.objects("model_presets").mapNotNull {
            val id = it.word("id") ?: return@mapNotNull null
            val words = "${it.word("label")} — ${it.word("file_name")} (${voiceBytes(it.millis("size_bytes") ?: 0)})"
            Option(id, words + if (it.flag("installed")) " · installed" else "")
        }.ifEmpty { listOf(Option("base", "Base (multilingual) — ggml-base.bin (141.1 MiB)")) }
        val selected = presets.firstOrNull { it.value == preset } ?: presets.first()
        val start: (String, String?) -> Unit = { target, chosen ->
            installWork.run {
                notice = null
                status.value = api.installVoice(target, chosen)
                status.refresh()
            }
        }
        if (support?.flag("automated") == true) Button("Install whisper-cli", icon = Lucide.Download, enabled = !installing && !work.busy) { start("binary", null) }
        Field("Managed model") { Select("Managed model", presets, selected.value, { preset = it }, enabled = !installing && !work.busy) }
        Button("Download model", icon = Lucide.Download, enabled = !installing && !work.busy) { start("model", selected.value) }
        if (phase == "running") {
            VoiceProgress(install)
            Button(if (cancelWork.busy) "Cancelling…" else "Cancel", enabled = !cancelWork.busy) {
                cancelWork.run { status.value = api.cancelVoice(); status.refresh() }
            }
        } else if (phase == "failed") install.word("message")?.let { Alert(it) }
        else install?.word("message")?.let { Note(it) }
        val manual = if (phase == "failed") install.word("instructions") else
            support?.takeIf { !it.flag("automated") && current.objects("checks").none { check -> check.word("id") == "binary" && check.word("status") == "ok" } }?.word("instructions")
        manual?.let {
            Label("Manual whisper-cli installation")
            Text(it)
            CopySetting("Copy instructions", it)
            PlainButton("Re-check", onClick = status::refresh)
        }
        Field("Binary path", hint = "Leave empty to auto-detect zerohead's managed whisper-cli or system PATH.") {
            Input(path, { path = it }, "Binary path", placeholder = "whisper-cli", enabled = !work.busy)
        }
        Field("Model path", hint = "Leave empty to auto-detect a downloaded GGML .bin model from zerohead's voice folder.") {
            Input(model, { model = it }, "Model path", placeholder = "ggml-base.bin", enabled = !work.busy)
        }
        Note("Audio stays on the computer and is deleted right after transcription.")
    }
    if (mode == "api") {
        Field("Endpoint URL") { Input(url, { url = it }, "Endpoint URL", placeholder = "https://api.openai.com/v1/audio/transcriptions", enabled = !work.busy) }
        if (current.flag("api_key_set")) {
            Note("Key saved")
            Actions {
                Button(if (replace) "Cancel replacement" else "Replace key", enabled = !work.busy) {
                    replace = !replace
                    secret.edit { replace(0, length, "") }
                }
                PlainButton("Clear key", enabled = !work.busy) { save(true) }
            }
        }
        if (!current.flag("api_key_set") || replace) Field("API key") {
            PasswordInput(secret, "API key", enabled = !work.busy) { save(false) }
        }
        Note("Audio is sent to your configured HTTPS endpoint for transcription, then deleted locally.")
    }
    Actions {
        Button(if (work.busy) "Working…" else "Save", enabled = !work.busy) { save(false) }
        Button("Test setup", enabled = !work.busy && !dirty && !installing) {
            work.run {
                notice = null
                val result = api.testVoice()
                val words = result.word("message") ?: "Could not test voice settings."
                if (!result.flag("ok")) error(words)
                notice = words
            }
        }
    }
    app.zerohead.mobile.desktop.HoldRestart { dirty || installing }
    if (dirty) Note("Save changes before testing.")
    notice?.let { Note(it) }
    Trouble(work.error)
    Trouble(installWork.error)
    Trouble(cancelWork.error)
}

@Composable
private fun VoiceDiagnostics(status: JsonObject) {
    val checks = status.objects("checks")
    if (checks.isEmpty() && status.word("mode") == "local") Note(if (status.flag("whisper_detected")) "whisper-cli detected" else "whisper-cli not detected")
    val states = mapOf("ok" to "Ready", "missing" to "Needs setup", "error" to "Needs attention", "optional" to "Optional")
    val sources = mapOf("configured" to "Configured", "managed" to "Zerohead managed", "path" to "System PATH")
    checks.forEach {
        val state = it.word("status").orEmpty()
        SettingRow(it.word("label").orEmpty(), states[state] ?: state)
        it.word("message")?.let { message -> Note(message) }
        it.word("path")?.let { path -> Note(listOfNotNull(path, sources[it.word("source")]).joinToString(" · ")) }
    }
}

@Composable
private fun VoiceProgress(install: JsonObject) {
    Text(install.word("step") ?: "Installing…")
    val bytes = install.millis("downloaded_bytes")?.let { downloaded ->
        install.millis("total_bytes")?.takeIf { it > 0 }?.let { "${voiceBytes(downloaded)} / ${voiceBytes(it)}" } ?: voiceBytes(downloaded)
    }
    val percent = install.number("percent")
    val progress = listOfNotNull(bytes, percent?.let { "$it%" }).joinToString(" · ")
    if (progress.isNotEmpty()) Note(progress)
    if (percent != null) BudgetBar(percent.coerceIn(0, 100), "Voice install progress: $progress")
}

private fun voiceBytes(bytes: Long): String {
    val unit = if (bytes >= 1_048_576) 1_048_576 else if (bytes >= 1024) 1024 else return "$bytes B"
    val tenths = (bytes.toDouble() * 10 / unit).roundToLong()
    return "${tenths / 10}.${tenths % 10} ${if (unit == 1024) "KiB" else "MiB"}"
}
