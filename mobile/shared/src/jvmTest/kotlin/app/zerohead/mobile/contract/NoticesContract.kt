package app.zerohead.mobile.contract

import app.zerohead.mobile.desktop.NoticePosted
import app.zerohead.mobile.desktop.NoticesStatus

class NoticesContract : Contract("NoticePosted" to NoticePosted.serializer(), "NoticesStatus" to NoticesStatus.serializer())
