package app.zerohead.mobile.contract

import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.MemoryPageInfo
import app.zerohead.mobile.model.MemoryProposal

class MemoryContract : Contract("MemoryAuthor" to MemoryAuthor.serializer(), "MemoryProposal" to MemoryProposal.serializer(), "MemoryPageInfo" to MemoryPageInfo.serializer())
