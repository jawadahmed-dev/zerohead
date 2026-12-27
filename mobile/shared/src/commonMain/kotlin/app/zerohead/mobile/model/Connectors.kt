package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ConnectorComposio(val toolkit: String, @SerialName("account_status") val accountStatus: String)

@Serializable
data class ConnectorSignIn(@SerialName("app_id") val appId: String, val account: String? = null, @SerialName("needs_sign_in") val needsSignIn: Boolean)

@Serializable
data class Connector(
    val id: String,
    val kind: String,
    val name: String,
    val enabled: Boolean,
    val composio: ConnectorComposio? = null,
    @SerialName("sign_in") val signIn: ConnectorSignIn? = null,
)

@Serializable
data class TriggerHold(val cap: String, val limit: Int)

@Serializable
data class Trigger(
    val id: String,
    @SerialName("connector_id") val connectorId: String,
    val toolkit: String,
    val name: String,
    val rule: String,
    val resume: String,
    val paused: Boolean,
    val held: TriggerHold? = null,
)
