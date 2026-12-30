package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.AgentChanges
import app.zerohead.mobile.data.ChatBridgeSettingsChanges
import app.zerohead.mobile.data.DeviceSettingsChanges
import app.zerohead.mobile.data.deviceSettings
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.chatBridge
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.flag
import app.zerohead.mobile.lib.word
import app.zerohead.mobile.model.ChatBridgeChannel
import app.zerohead.mobile.model.ChatBridgePair
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

private val platforms = listOf(Option("telegram", "Telegram"), Option("slack", "Slack"), Option("whatsapp", "WhatsApp"))

@Composable
internal fun ChatBridgeCard(here: Here) {
    val channels = rememberLive(here.computer, "chat-bridge", ChatBridgeSettingsChanges::status) { here.computer.chatBridge.status() }
    var tab by rememberSaveable { mutableStateOf("telegram") }
    val channel = channels.value?.firstOrNull { it.platform == tab }
    val mayChange = here.levels.hasRemoteSettings
    val state = when {
        channels.value == null -> "Checking…"
        channel == null -> "Not set up"
        channel.state == "connected" -> channel.pairedLabel?.let { "Connected ($it)" } ?: "Connected"
        channel.state == "awaiting_pair" -> "Awaiting pair"
        channel.state == "error" -> "Error"
        channel.tokenSet -> "Paused"
        else -> "Not set up"
    }
    var activePair by remember(here.computer) { mutableStateOf<ChatBridgePair?>(null) }
    LaunchedEffect(activePair) {
        activePair?.let {
            delay((it.expiresAt - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0))
            activePair = null
            channels.refresh()
        }
    }
    SettingsCard("Chat bridge", Lucide.MessageSquare, head = { Note(state) }) {
        Alert("Messages sent over Telegram, Slack, or WhatsApp pass through those platforms' servers without end-to-end encryption with zerohead. When enabled, company names, agent names, Inbox titles, and short snippets leave the computer. Turn on Titles only to omit the snippets.", tone = AlertTone.WARNING)
        Tabs(platforms.map { it to null }, tab, { tab = it })
        Loaded(channels, "Checking the chat bridge…") {
            key(tab) {
                val needsLink = tab == "whatsapp" && LocalPlaces.current?.now?.here == true
                val link = rememberLive(here.computer, "remote-access", DeviceSettingsChanges::connected, ask = needsLink) { here.computer.deviceSettings.status() }
                if (needsLink) Loaded(link, "Checking this computer…") {
                    if (!it.linked) NeedsAccount("To receive WhatsApp messages, add this computer to a free zerohead account.")
                }
                val work = rememberWork()
                var notice by remember { mutableStateOf<String?>(null) }
                val api = here.computer.chatBridge
                channel?.lastError?.let { Alert(it) }
                notice?.let { Note(it) }
                Trouble(work.error)
                if (!mayChange) Note(ON_THE_COMPUTER)
                if (channel == null || !channel.tokenSet) {
                    if (mayChange && (!needsLink || link.value?.linked == true)) ChatCredentials(tab, work.busy) { values ->
                        work.run {
                            notice = null
                            channels.value = api.configure(tab, values)
                            notice = "Credentials verified and sealed on the computer."
                        }
                    }
                } else {
                    val matchingPair = activePair?.takeIf { it.platform == tab && channel.expiresAt == it.expiresAt }
                    ChatChannel(here, channel, mayChange, work.busy, matchingPair,
                        onPair = {
                            work.run {
                                val (code, status) = api.pair(tab)
                                activePair = code
                                channels.value = status
                            }
                        },
                        onCancelPair = { work.run { channels.value = api.cancel(tab); activePair = null } },
                        onTest = { work.run { notice = api.test(tab) } },
                        onOptions = { patch ->
                            work.run {
                                notice = null
                                channels.value = api.options(tab, buildJsonObject {
                                    channel.config.forEach { (key, value) -> put(key, value) }
                                    patch()
                                })
                            }
                        },
                        onUnpair = {
                            channels.value = api.unpair(tab)
                            activePair = null
                            notice = "Unpaired chat account."
                        },
                        onRemove = {
                            channels.value = api.remove(tab)
                            activePair = null
                            notice = "Removed credentials and stopped bridge."
                        },
                    )
                }
            }
        }
    }
}

private data class ChatSecret(val key: String, val label: String, val hint: String? = null)

@Composable
private fun ChatCredentials(platform: String, busy: Boolean, onSave: (Map<String, String>) -> Unit) {
    val fields = when (platform) {
        "telegram" -> listOf(ChatSecret("bot_token", "Telegram bot token", "Create a bot with @BotFather and paste the token here. zerohead uses local long-polling with no open ports."))
        "slack" -> listOf(
            ChatSecret("app_token", "Slack app-level token (Socket Mode)", "Starts with xapp-. Uses outbound Socket Mode WebSocket with no public webhook."),
            ChatSecret("bot_token", "Slack bot token", "Starts with xoxb-."),
        )
        else -> listOf(
            ChatSecret("access_token", "Meta Cloud API access token", "Inbound WhatsApp events require zerohead Connect to relay signed webhooks."),
            ChatSecret("app_secret", "Meta App Secret"),
            ChatSecret("verify_token", "Webhook Verify Token"),
        )
    }
    val inputs = remember(platform) { fields.associateWith { TextFieldState() } }
    var phone by remember(platform) { mutableStateOf("") }
    HoldRestart { phone.isNotBlank() }
    val ready = inputs.values.all { it.text.isNotBlank() } && (platform != "whatsapp" || phone.isNotBlank())
    val save: () -> Unit = {
        if (ready && !busy) {
            val values = inputs.mapKeys { it.key.key }.mapValues { it.value.text.toString().trim() }.toMutableMap()
            if (platform == "whatsapp") values["phone_number_id"] = phone.trim()
            inputs.values.forEach { input -> input.edit { replace(0, length, "") } }
            onSave(values)
        }
    }
    inputs.entries.forEachIndexed { index, (field, input) ->
        Field(field.label, hint = field.hint) { PasswordInput(input, field.label, enabled = !busy, onGo = save) }
        if (platform == "whatsapp" && index == 0) {
            Field("Phone Number ID") { Input(phone, { phone = it }, "Phone Number ID", enabled = !busy) }
        }
    }
    Button("Save & verify credentials", enabled = ready && !busy, onClick = save)
}

@Composable
private fun ChatChannel(
    here: Here,
    channel: ChatBridgeChannel,
    mayChange: Boolean,
    busy: Boolean,
    pair: ChatBridgePair?,
    onPair: () -> Unit,
    onCancelPair: () -> Unit,
    onTest: () -> Unit,
    onOptions: (JsonObjectBuilder.() -> Unit) -> Unit,
    onUnpair: suspend () -> Unit,
    onRemove: suspend () -> Unit,
) {
    val config = channel.config
    val canEdit = mayChange && !busy
    val companies = here.companies
    val companyId = config.word("default_company_id") ?: companies.firstOrNull()?.id ?: here.company.id
    val agents = rememberLive(here.computer, "$companyId/chat-intake-agents", { it.companyId == companyId && AgentChanges.list(it) },
        ask = companyId.isNotEmpty() && companyId != here.company.id,
    ) { here.computer.company(companyId).agents.list() }
    val availableAgents = if (companyId == here.company.id) here.all.agents.value.orEmpty() else agents.value.orEmpty()
    var confirmation by remember { mutableStateOf<String?>(null) }
    Hairline()
    SettingRow("Bot", channel.botLabel ?: "Configured")
    channel.pairedLabel?.let { SettingRow("Paired with", it) }
    channel.lastConnectedAt?.let { Note("Last seen ${clockTime(it, here.all.now)}") }
    channel.hookUrl?.let { SettingRow("Webhook URL", it) }
    if (mayChange && !channel.paired) {
        if (pair != null && pair.expiresAt > here.all.now) {
            Note("Open a private DM with your bot and send this code within 10 minutes:")
            Text("/pair ${pair.code}")
            PlainButton("Cancel code", enabled = !busy, onClick = onCancelPair)
        } else {
            Note("Generate a one-time code to bind your private chat.")
            Button("Generate pairing code", enabled = !busy, onClick = onPair)
        }
    }
    BridgeCheck("Titles only", "Omit body snippets and send only the 120-character headline.", config, "titles_only", canEdit, onOptions)
    BridgeCheck("Require typed confirmation for approvals", "Reply with a short code instead of one-tap Approve. Agent deletion always requires the app.", config, "confirm_approvals", canEdit, onOptions)
    Field("Default company") {
        Select("Default company", listOf(Option("", "First company")) + companies.map { Option(it.id, it.name) },
            config.word("default_company_id").orEmpty(), { next ->
                onOptions { put("default_company_id", next.ifEmpty { null }); put("default_agent_id", null as String?) }
            }, enabled = canEdit)
    }
    Field("Default intake agent") {
        Select("Default intake agent", listOf(Option("", "Require @Agent (or sole top agent)")) + availableAgents.map { Option(it.id, it.name) },
            config.word("default_agent_id").orEmpty(), { next ->
                onOptions { put("default_agent_id", next.ifEmpty { null }) }
            }, enabled = canEdit)
    }
    BridgeCheck("Confirm voice notes before acting", "Show Save note, Create task, and Cancel buttons first. Voice notes target applies when confirmation is turned off.", config, "voice_confirm_first", canEdit, onOptions, default = true)
    Field("Voice notes target") {
        Select("Voice notes target", listOf(Option("task", "Task"), Option("note", "Note"), Option("note_and_task", "Note + task")),
            config.word("voice_target") ?: "task", { next -> onOptions { put("voice_target", next) } }, enabled = canEdit)
    }
    TextLink("Settings → Apps and tools → Voice") { here.go(SettingsRoute("tools", "voice")) }
    val running = config.flag("enabled", true)
    Actions {
        if (channel.paired) Button("Send test message", enabled = !busy, onClick = onTest)
        if (running || mayChange) Button(if (running) "Pause" else "Resume", enabled = !busy) { onOptions { put("enabled", !running) } }
        if (channel.paired) Button("Unpair", enabled = !busy) { confirmation = "unpair" }
        Button("Disconnect", enabled = !busy) { confirmation = "remove" }
    }
    when (confirmation) {
        "unpair" -> ConfirmSheet("Unpair this chat account?", "Pair it again to receive messages in this chat.", "Unpair", { confirmation = null }, calm = true) {
            onUnpair(); confirmation = null
        }
        "remove" -> ConfirmSheet("Disconnect this chat bridge?", "Its credentials are removed and the bridge stops.", "Disconnect", { confirmation = null }, calm = true) {
            onRemove(); confirmation = null
        }
    }
}

@Composable
private fun BridgeCheck(
    label: String, hint: String, config: JsonObject, field: String, enabled: Boolean,
    onOptions: (JsonObjectBuilder.() -> Unit) -> Unit, default: Boolean = false,
) {
    Check(label, config.flag(field, default), { next -> onOptions { put(field, next) } }, hint = hint, enabled = enabled)
}
