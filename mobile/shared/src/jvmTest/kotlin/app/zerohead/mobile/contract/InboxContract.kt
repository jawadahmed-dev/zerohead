package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Inbox
import app.zerohead.mobile.model.InboxItem

class InboxContract : Contract("InboxItem" to InboxItem.serializer(), "InboxListResult" to Inbox.serializer())
