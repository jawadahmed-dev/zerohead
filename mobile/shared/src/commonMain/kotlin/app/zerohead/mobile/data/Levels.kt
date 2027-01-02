package app.zerohead.mobile.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import app.zerohead.mobile.rpc.ConnectionState

/**
 * What the computer's zerohead can do, by its `api_level`, under the names of
 * `contract/apiLevels.ts`. This app needs level 78 (`RpcClient.MIN_SERVER_API_LEVEL`), so
 * everything up to there is always there and has no question here.
 */
class Levels(val level: Int) {
    /** A bot's look and voice, and what it does at this moment. */
    val hasBotCharacter: Boolean get() = level >= BOT_CHARACTER_API_LEVEL

    /**
     * A phone may change what only an app on the computer itself could before. On an older computer
     * these settings can be read and not changed, and say `ON_THE_COMPUTER`.
     */
    val hasRemoteSettings: Boolean get() = level >= REMOTE_SETTINGS_API_LEVEL

    val hasTelemetry: Boolean get() = level >= TELEMETRY_API_LEVEL

    /** Emojis on messages in chats. */
    val hasReactions: Boolean get() = level >= REACTIONS_API_LEVEL
    val hasDocumentAttachments: Boolean get() = level >= DOCUMENT_ATTACHMENTS_API_LEVEL
    val hasPageCards: Boolean get() = level >= PAGE_CARD_API_LEVEL

    /** The owner's own order of the agents. */
    val hasAgentOrder: Boolean get() = level >= AGENT_ORDER_API_LEVEL

    /** Work that reaches its time limit goes on by itself once. */
    val hasTimeLimit: Boolean get() = level >= TIME_LIMIT_API_LEVEL
    val hasTimeZone: Boolean get() = level >= TIME_ZONE_API_LEVEL

    /** Steps that follow each other, on routines and triggers. */
    val hasSteps: Boolean get() = level >= STEPS_API_LEVEL
    val hasRoutineTimes: Boolean get() = level >= ROUTINE_TIMES_API_LEVEL

    /** An app on the computer itself can turn its alerts on and off and ask for a test. */
    val hasNoticeControls: Boolean get() = level >= NOTICE_CONTROLS_API_LEVEL

    /** Everything in one file and back, and why all agents wait (`agents.hold_status`). */
    val hasYourData: Boolean get() = level >= BACKUP_API_LEVEL

    /** A task made in a chat stands there as a card, and the same key makes it once (`chat_task_id` and `key` of `tasks.create`). */
    val hasTasksInChat: Boolean get() = level >= ACCOUNT_API_LEVEL

    /** The approved apps with their groups, and the card with which a bot asks for one. */
    val hasApprovedApps: Boolean get() = level >= APPROVED_APPS_API_LEVEL

    companion object {
        const val APPROVED_APPS_API_LEVEL = 92
        const val BACKUP_API_LEVEL = 90
        const val BOT_CHARACTER_API_LEVEL = 79
        const val REMOTE_SETTINGS_API_LEVEL = 80
        const val TELEMETRY_API_LEVEL = 82
        const val REACTIONS_API_LEVEL = 83
        const val NOTICE_CONTROLS_API_LEVEL = 85
        const val AGENT_ORDER_API_LEVEL = 86
        const val TIME_LIMIT_API_LEVEL = 87
        const val TIME_ZONE_API_LEVEL = 90
        const val DOCUMENT_ATTACHMENTS_API_LEVEL = 88
        const val STEPS_API_LEVEL = 89
        const val ROUTINE_TIMES_API_LEVEL = 90
        const val ACCOUNT_API_LEVEL = 90
        const val PAGE_CARD_API_LEVEL = 90
    }
}

/** From here on an app on the computer itself is told what Web Push sends (`notices.listen`). */
internal const val NOTICES_API_LEVEL = 84

/** The level of the connected computer. It stays while the connection is gone for a moment. */
@Composable
fun rememberLevels(computer: Computer): Levels {
    val level by produceState(computer.server?.apiLevel ?: 0, computer) {
        computer.rpc.state.collect { if (it is ConnectionState.Connected) value = it.server.apiLevel }
    }
    return androidx.compose.runtime.remember(level) { Levels(level) }
}
