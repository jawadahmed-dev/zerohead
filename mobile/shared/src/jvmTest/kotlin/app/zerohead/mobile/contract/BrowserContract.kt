package app.zerohead.mobile.contract

import app.zerohead.mobile.data.BrowserInputDone
import app.zerohead.mobile.model.BrowserSession
import app.zerohead.mobile.model.BrowserTab
import app.zerohead.mobile.model.BrowserWatch

class BrowserContract : Contract(
    "BrowserSessionSummary" to BrowserSession.serializer(),
    "BrowserTabSummary" to BrowserTab.serializer(),
    "BrowserWatchResult" to BrowserWatch.serializer(),
    "BrowserInputResult" to BrowserInputDone.serializer(),
)
