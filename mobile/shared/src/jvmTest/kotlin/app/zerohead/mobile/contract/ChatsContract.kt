package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.model.BotDoing
import app.zerohead.mobile.model.BotEntry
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
)
