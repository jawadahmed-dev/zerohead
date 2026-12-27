package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.ApprovalAsker
import app.zerohead.mobile.model.ApprovalHandoff
import app.zerohead.mobile.model.ApprovalPayload
import app.zerohead.mobile.model.ApprovalPayloadPart
import app.zerohead.mobile.model.AskRequest
import app.zerohead.mobile.model.DeleteRequest
import app.zerohead.mobile.model.ExternalAction

class ApprovalsContract : Contract(
    "ExternalAction" to ExternalAction.serializer(), "DeleteRequest" to DeleteRequest.serializer(), "AskRequest" to AskRequest.serializer(),
    "ApprovalAsker" to ApprovalAsker.serializer(), "ApprovalHandoff" to ApprovalHandoff.serializer(), "Approval" to Approval.serializer(),
    "ApprovalPayloadPart" to ApprovalPayloadPart.serializer(), "ApprovalPayload" to ApprovalPayload.serializer(),
)
