package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class SearchContract : Contract(
    "Routine" to SearchRoutine.serializer(),
    "BotSearchHit" to BotSearchHit.serializer(),
    "BotChatsSearchResult" to BotSearchPage.serializer(),
    "PersonMatchCandidate" to PersonCandidate.serializer(),
    "PeopleResolutionResult" to PeopleMatch.serializer(),
    "CaptureCreatePerson" to CapturePerson.serializer(),
    "CaptureCreateResult" to SavedCapture.serializer(),
    "OperatorConfig" to OperatorConfig.serializer(),
    "OperatorAskResult" to OperatorTurnId.serializer(),
    "UiBlockRecord" to OperatorBlock.serializer(),
    "UiBlocksResolveResult" to OperatorApply.serializer(),
)
