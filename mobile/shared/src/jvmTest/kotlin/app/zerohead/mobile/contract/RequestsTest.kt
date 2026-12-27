package app.zerohead.mobile.contract

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RequestsTest {
    @Test
    fun aRequestIsRefusedAsTheComputerRefusesIt() {
        // The one that left Decided with an error on a phone.
        assertNotNull(refusal("approvals.list", buildJsonObject { put("company_id", "c1"); put("status", "all") }))
        assertNull(refusal("approvals.list", buildJsonObject { put("company_id", "c1"); put("status", "pending") }))
        assertNull(refusal("approvals.list", buildJsonObject { put("company_id", "c1"); put("limit", 200) }))
        assertNotNull(refusal("approvals.list", buildJsonObject { }))
    }
}
