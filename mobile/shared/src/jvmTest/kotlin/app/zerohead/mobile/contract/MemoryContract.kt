package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class MemoryContract : Contract(
    "MemoryAuthor" to MemoryAuthor.serializer(),
    "MemoryProposal" to MemoryProposal.serializer(),
    "MemoryPageInfo" to MemoryPageInfo.serializer(),
    "MemoryPage" to MemoryPage.serializer(),
    "MemorySnippetPart" to MemorySnippet.serializer(),
    "MemorySearchHit" to MemoryHit.serializer(),
    "MemoryChangedPath" to MemoryChangedPath.serializer(),
    "MemoryChange" to MemoryChange.serializer(),
    "MemoryChangesResult" to MemoryChangePage.serializer(),
    "MemoryGraphPage" to MemoryGraphPage.serializer(),
    "MemoryGraphLink" to MemoryGraphLink.serializer(),
    "MemoryGraphResult" to MemoryGraph.serializer(),
)
