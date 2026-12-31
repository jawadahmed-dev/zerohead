package app.zerohead.mobile.connect

import kotlinx.serialization.json.JsonObject

/** Why a channel ended, or why it could not be opened (PROTOCOL.md §6.6 and §9.6). */
class ChannelClosed(val code: Int, val reason: String = "") : Exception("channel closed: $code $reason") {
    companion object {
        const val NORMAL = 1000
        const val UNSUPPORTED_DATA = 1003
        const val DROPPED = 1006
        const val TOO_BIG = 1009
        const val DECRYPTION_FAILED = 4400

        // The app's own, for what the service answers before a socket opens.
        const val SIGNED_OUT = 4900
        const val DEVICE_NOT_FOUND = 4901
        const val COMPUTER_NOT_FOUND = 4902
        const val SERVICE_ERROR = 4904

        // The desktop app's own, for the zerohead on the same computer.
        const val NOT_RUNNING = 4910
        const val NOT_LET_IN = 4911

        /** It cannot prove that it is the zerohead that wrote the access file, so it was told nothing. */
        const val NOT_OURS = 4912

        /** It is from before there was such a proof. */
        const val NO_PROOF = 4913
    }
}

/** A request the Connect service refused. [code] is its own error code, and [details] what it says beside it. */
class ServiceError(val status: Int, val code: String, message: String, val details: JsonObject? = null) : Exception(message)
