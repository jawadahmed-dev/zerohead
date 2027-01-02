package app.zerohead.mobile.data

import app.zerohead.mobile.model.*
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.*

val CompanyApi.connectors get() = ConnectorsApi(this)

class ConnectorsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Connector> = company.read("connectors.list").field("connectors")
    suspend fun triggers(): List<Trigger> = company.read("triggers.list").field("triggers")

    suspend fun apps(): AppSignInCatalog = company.read("app_sign_in.apps").whole()

    suspend fun startSignIn(app: String, connector: String?, local: Boolean = false, open: (String) -> Unit): AppSignIn {
        val result = company.change("app_sign_in.start") {
            if (connector == null) put("app_id", app) else put("connector_id", connector)
        }.jsonObject.getValue("sign_in").jsonObject
        return openSignIn(result, local, open)
    }

    suspend fun resumeSignIn(id: String, local: Boolean = false, open: (String) -> Unit): AppSignIn = openSignIn(signInResult(id), local, open)

    suspend fun signIn(id: String): AppSignIn = signInResult(id).whole()

    suspend fun cancelSignIn(id: String): AppSignIn = company.change("app_sign_in.cancel") {
        put("sign_in_id", id)
    }.field("sign_in")

    private suspend fun signInResult(id: String): JsonObject = company.read("app_sign_in.get") {
        put("sign_in_id", id)
    }.jsonObject.getValue("sign_in").jsonObject

    private fun openSignIn(result: JsonObject, local: Boolean, open: (String) -> Unit): AppSignIn {
        val attempt = result.whole<AppSignIn>()
        if (attempt.state == "waiting" && (local || !attempt.onlyOnComputer)) result["url"]?.jsonPrimitive?.contentOrNull?.let(open)
        return attempt
    }

    suspend fun presets(): List<ConnectorPreset> = company.computer.read("connectors.presets").field("presets")

    suspend fun addPreset(preset: String, server: String, secret: String): Connector =
        company.change("connectors.create") {
            put("preset_id", preset)
            if (server.isNotEmpty()) put("preset_server", server)
            if (secret.isNotEmpty()) put("credential", secret)
        }.field("connector")

    suspend fun custom(name: String, slug: String, url: String, auth: ConnectorAuth, secret: String, headers: JsonObject, approval: String): Connector =
        company.change("connectors.create") {
            put("name", name)
            put("slug", slug)
            put("url", url)
            put("auth", connectorAuth(auth))
            put("headers", headers)
            put("approval", buildJsonObject { put("type", approval) })
            if (secret.isNotEmpty()) put("credential", secret)
        }.field("connector")

    suspend fun update(id: String, values: JsonObjectBuilder.() -> Unit) {
        company.change("connectors.update") { put("connector_id", id); values() }
    }

    suspend fun secret(id: String, secret: String) {
        company.change("connectors.set_credential") { put("connector_id", id); put("credential", secret) }
    }

    suspend fun delete(id: String) {
        company.change("connectors.delete") { put("connector_id", id) }
    }

    suspend fun test(id: String): ConnectorToolList =
        company.change("connectors.test") { put("connector_id", id) }.whole()

    suspend fun approval(id: String, tool: String, ask: Boolean) {
        company.change("connectors.set_tool_approval") {
            put("connector_id", id)
            put("tool", tool)
            put("needs_approval", ask)
        }
    }

    suspend fun granular(): Boolean = company.read("companies.settings").jsonObject["settings"]
        ?.jsonObject?.get("granular_connector_access")?.jsonPrimitive?.booleanOrNull ?: false

    suspend fun grants(id: String): List<ConnectorGrant> =
        company.read("connectors.grants") { put("connector_id", id) }.field("grants")

    suspend fun grant(id: String, agent: String, scope: String, tools: Set<String>) {
        company.change(if (scope == "none") "connectors.revoke" else "connectors.grant") {
            put("connector_id", id)
            put("agent_id", agent)
            if (scope != "none") putJsonObject("scope") {
                put("type", scope)
                if (scope == "tools") put("tools", JsonArray(tools.map(::JsonPrimitive)))
            }
        }
    }

    suspend fun calls(id: String, before: String? = null): ConnectorCallPage = company.read("connectors.calls") {
        put("connector_id", id)
        before?.let { put("before", it) }
    }.whole()

    suspend fun composioReady(): Boolean = company.computer.read("composio.status").jsonObject
        .getValue("key").jsonObject.getValue("set").jsonPrimitive.boolean || composioCli().let {
        it.phase == "signed_in" && it.calls == "cli"
    }

    suspend fun composioCli(): ComposioCliView = company.computer.read("composio.cli_status").whole()

    suspend fun composioInstall(command: String) {
        company.computer.change("composio.cli_install") { put("confirm", command) }
    }

    suspend fun composioLogin() {
        company.computer.change("composio.cli_login")
    }

    suspend fun openComposioLogin(open: (String) -> Unit) {
        val url = company.computer.read("composio.cli_status").jsonObject["login_url"]?.jsonPrimitive?.contentOrNull
        if (url != null) open(url) else error("The sign-in page is unavailable. Try again.")
    }

    suspend fun toolkits(query: String = ""): List<ComposioToolkit> = company.computer.read("composio.toolkits") {
        if (query.isNotBlank()) put("search", query)
    }.field("toolkits")

    suspend fun accounts(): ComposioAccounts = company.read("composio.accounts").whole()

    suspend fun composioConnect(toolkit: String, connector: String?, secret: String, open: (String) -> Unit): Connector {
        val result = company.change("composio.connect") {
            put("toolkit", toolkit)
            connector?.let { put("connector_id", it) }
            if (secret.isNotEmpty()) put("api_key", secret)
        }.jsonObject
        result["redirect_url"]?.jsonPrimitive?.contentOrNull?.let(open)
        return result.field("connector")
    }

    suspend fun composioDisconnect(id: String) {
        company.change("composio.disconnect") { put("connector_id", id) }
    }

    suspend fun composioVersion(id: String) {
        company.change("composio.update_version") { put("connector_id", id) }
    }

    suspend fun composioImport() {
        company.change("composio.import")
    }

    suspend fun composioTools(id: String): ComposioTools =
        company.read("composio.toolkit_tools") { put("connector_id", id) }.whole()

    suspend fun triggerDelivery(): TriggerDelivery = company.computer.read("composio.status").field("triggers")

    suspend fun setTriggerDelivery(on: Boolean) {
        company.computer.change("composio.set_triggers") { put("on", on) }
    }

    suspend fun triggerTypes(id: String): List<TriggerType> =
        company.read("triggers.types") { put("connector_id", id) }.field("types")

    suspend fun triggerEvents(id: String): List<TriggerEvent> =
        company.read("triggers.events") { put("trigger_id", id) }.field("events")

    suspend fun triggerCreate(id: String, fields: JsonObjectBuilder.() -> Unit) {
        company.change("triggers.create") { put("connector_id", id); fields() }
    }

    suspend fun triggerUpdate(id: String, fields: JsonObjectBuilder.() -> Unit) {
        company.change("triggers.update") { put("trigger_id", id); fields() }
    }

    suspend fun triggerDelete(id: String) {
        company.change("triggers.delete") { put("trigger_id", id) }
    }
}

internal fun connectorAuth(auth: ConnectorAuth) = buildJsonObject {
    put("type", auth.type)
    auth.name?.let { put("name", it) }
}

object ConnectorChanges {
    fun list(event: ServerEvent) = event.name == "connector.created" || event.name == "connector.updated" || event.name == "connector.deleted"

    fun grants(event: ServerEvent) = list(event) || event.name == "connector.granted" || event.name == "connector.revoked"

    fun signIn(event: ServerEvent) = event.name == "app_sign_in.changed"

    fun triggers(event: ServerEvent) = event.name.startsWith("trigger.")

    fun calls(event: ServerEvent) = event.name == "connector.call"

    fun settings(event: ServerEvent) = event.name == "company.settings_updated"
}
