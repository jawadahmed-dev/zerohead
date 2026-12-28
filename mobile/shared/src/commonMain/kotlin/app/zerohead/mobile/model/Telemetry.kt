package app.zerohead.mobile.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Whether the computer sends usage statistics, and whether it still has to say so. */
@Serializable
data class TelemetryStatus(
    val enabled: Boolean,
    @SerialName("why_not") val whyNot: String? = null,
    val notice: Boolean,
)
