package app.zerohead.mobile.contract

import app.zerohead.mobile.model.BotAsk
import app.zerohead.mobile.model.BotChatModel
import app.zerohead.mobile.model.BotLivePart
import app.zerohead.mobile.model.BotQuote
import app.zerohead.mobile.model.BotResultItem
import app.zerohead.mobile.model.BotResultsPage
import app.zerohead.mobile.model.BotSearchHit
import app.zerohead.mobile.model.BotSearchPage
import app.zerohead.mobile.model.BotSourceChat
import app.zerohead.mobile.model.BotStart
import app.zerohead.mobile.model.BotVoice
import app.zerohead.mobile.model.BotWork
import app.zerohead.mobile.model.OldCard
import app.zerohead.mobile.model.ChatRoutine
import app.zerohead.mobile.model.ChatRunLog
import app.zerohead.mobile.model.ChatSummary
import app.zerohead.mobile.model.ChatModelCatalog
import app.zerohead.mobile.model.ChatModelOption
import app.zerohead.mobile.model.ChatSlash
import app.zerohead.mobile.model.HandoffView
import app.zerohead.mobile.model.OldChat
import app.zerohead.mobile.model.OldChatPage
import app.zerohead.mobile.model.OldMessage
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotDoing
import app.zerohead.mobile.model.BotEntry
import app.zerohead.mobile.model.BotReaction
import app.zerohead.mobile.model.BotList
import app.zerohead.mobile.model.BotLook
import app.zerohead.mobile.model.BotPage
import app.zerohead.mobile.model.BotPreview
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotRun
import app.zerohead.mobile.model.BotTask
import app.zerohead.mobile.model.BotThread
import app.zerohead.mobile.model.BotWait

class ChatsContract : Contract(
    "BotPreview" to BotPreview.serializer(), "BotLook" to BotLook.serializer(), "BotTask" to BotTask.serializer(), "BotDoing" to BotDoing.serializer(),
    "BotThread" to BotThread.serializer(), "BotRow" to BotRow.serializer(), "BotChatsListResult" to BotList.serializer(), "BotWait" to BotWait.serializer(),
    "BotRun" to BotRun.serializer(), "BotConversation" to BotConversation.serializer(), "Attachment" to Attachment.serializer(), "BotEntry" to BotEntry.serializer(),
    "BotEntriesPage" to BotPage.serializer(),
    "BotReaction" to BotReaction.serializer(),
    "BotVoice" to BotVoice.serializer(),
    "BotChatModel" to BotChatModel.serializer(),
    "BotStart" to BotStart.serializer(),
    "BotQuote" to BotQuote.serializer(),
    "BotSourceChat" to BotSourceChat.serializer(),
    "StandaloneChatUiBlockRecord" to OldCard.serializer(),
    "BotWork" to BotWork.serializer(),
    "BotAsk" to BotAsk.serializer(),
    "BotTaskCard" to app.zerohead.mobile.model.BotTaskCard.serializer(),
    "BotTaskPart" to app.zerohead.mobile.model.BotTaskPart.serializer(),
    "BotTaskRoutine" to app.zerohead.mobile.model.BotTaskRoutine.serializer(),
    "BotEarlierResult" to app.zerohead.mobile.model.BotEarlierResult.serializer(),
    "HandoffNeed" to app.zerohead.mobile.model.AskNeed.serializer(),
    "HandoffAbove" to app.zerohead.mobile.model.AskAbove.serializer(),
    "HandoffFrom" to app.zerohead.mobile.model.AskFrom.serializer(),
    "RootView" to app.zerohead.mobile.model.WaitRoot.serializer(),
    "BotSearchHit" to BotSearchHit.serializer(),
    "BotChatsSearchResult" to BotSearchPage.serializer(),
    "BotResultItem" to BotResultItem.serializer(),
    "BotChatsResultsResult" to BotResultsPage.serializer(),
    "BotChatsLiveResult" to BotLivePart.serializer(),
    "StandaloneChatSummary" to OldChat.serializer(),
    "StandaloneChatMessage" to OldMessage.serializer(),
    "StandaloneChatGetResult" to OldChatPage.serializer(),
    "SlashEntry" to ChatSlash.serializer(),
    "HandoffView" to HandoffView.serializer(),
    "Routine" to ChatRoutine.serializer(),
    "RunLogEntry" to ChatRunLog.serializer(),
    "BotSummary" to ChatSummary.serializer(),
    "HarnessModels" to ChatModelCatalog.serializer(),
    "ModelOption" to ChatModelOption.serializer(),
)
