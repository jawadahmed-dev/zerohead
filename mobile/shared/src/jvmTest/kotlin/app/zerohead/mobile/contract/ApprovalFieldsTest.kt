package app.zerohead.mobile.contract

import app.zerohead.mobile.data.knownApprovalFields
import kotlin.test.Test
import kotlin.test.assertEquals

class ApprovalFieldsTest {
    /** A new field has to be put on the screen before it is added to the list, or the owner says yes without reading it. */
    @Test
    fun everyFieldOfARequestIsKnown() {
        for ((inside, type) in mapOf("" to "Approval", "external" to "ExternalAction", "delete" to "DeleteRequest", "handoff" to "ApprovalHandoff")) {
            val sent = Regex("(\\w+)\\??: ").findAll(wireType(type).substringAfter("export type $type")).map { it.groupValues[1] }.toSet()
            assertEquals(sent, knownApprovalFields.getValue(inside), type)
        }
    }
}
