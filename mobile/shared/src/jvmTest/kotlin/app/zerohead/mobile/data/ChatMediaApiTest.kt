package app.zerohead.mobile.data

import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.word
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChatMediaApiTest {
    private val bytes = byteArrayOf(1, 2, 3, 4)

    @Test
    fun onlyOffersDocumentsAtLevel88() = runTest {
        for (level in listOf(87, 88)) {
            val channel = TableComputer(ANSWERS + mapOf(
                "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":$level"),
                "attachments.upload_start" to """{"upload_id":"staged","chunk_size":512000}""",
                "attachments.upload_chunk" to """{"received_bytes":4}""",
                "attachments.read" to """{"data_base64":"YSwxCg==","mime_type":"text/csv","offset":0,"bytes_read":4,"total_bytes":4,"done":true}""",
                "attachments.list_company" to """{"items":[],"total_count":0}""",
            ))
            val rpc = RpcClient { channel }
            rpc.start(backgroundScope)
            rpc.state.first { it is ConnectionState.Connected }
            val api = Computer(rpc).company("c1")
            val media = ChatMediaApi(api)
            val file = PhoneFile("report.csv", "text/csv", "a,1\n".encodeToByteArray())
            if (level == 87) {
                assertFailsWith<IllegalStateException> { media.stage(file) {} }
                assertEquals(0, channel.params("attachments.upload_start").size)
            } else {
                assertEquals("staged", media.stage(file) {})
                assertEquals("document", channel.params("attachments.upload_start").single().word("kind"))
                api.media.list(MediaFilter("document", "", "", "report", null))
                assertEquals("document", channel.params("attachments.list_company").single().word("kind"))
                val opened = media.attachment(Attachment("id", "report", kind = "document"))
                assertEquals(file.name, opened.name)
                assertContentEquals(file.bytes, opened.bytes)
            }
        }
    }

    @Test
    fun stagesTheFileAndAbortsAnIncompleteChunk() = runTest {
        val channel = TableComputer(ANSWERS + mapOf(
            "attachments.upload_start" to """{"upload_id":"staged","chunk_size":512000}""",
            "attachments.upload_chunk" to """{"received_bytes":4}""",
            "attachments.upload_abort" to """{"aborted":true}""",
        ))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val media = ChatMediaApi(Computer(rpc).company("c1"))
        val file = PhoneFile("photo.png", "image/png", bytes)
        val progress = mutableListOf<Int>()
        assertEquals("staged", media.stage(file) { progress += it })
        assertEquals(listOf(100), progress)
        assertEquals("c1", channel.params("attachments.upload_start").single().word("company_id"))
        assertEquals("AQIDBA==", channel.params("attachments.upload_chunk").single().word("data_base64"))

        channel.answers["attachments.upload_chunk"] = """{"received_bytes":3}"""
        assertFailsWith<IllegalArgumentException> { media.stage(file) {} }
        assertEquals("staged", channel.params("attachments.upload_abort").single().word("upload_id"))
    }

    @Test
    fun readsOldChatFilesUnderChatScope() = runTest {
        val channel = TableComputer(ANSWERS + (
            "attachments.read" to """{"data_base64":"AQIDBA==","mime_type":"image/png","offset":0,"bytes_read":4,"total_bytes":4,"done":true}"""
        ))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val file = ChatMediaApi(Computer(rpc).company("c1")).attachment(Attachment("id", "image", kind = "image", chatId = "old"))
        assertContentEquals(bytes, file.bytes)
        assertEquals("image.png", file.name)
        val params = channel.params("attachments.read").single()
        assertEquals("old", params.word("chat_id"))
        assertEquals(null, params.word("company_id"))
    }

    @Test
    fun transcribesUsingTheCompanyAndRecordingLength() = runTest {
        val channel = TableComputer(ANSWERS + mapOf(
            "capture.audio_start" to """{"upload_id":"recording","chunk_size":512000}""",
            "capture.audio_chunk" to """{"received_bytes":4}""",
            "capture.audio_finish" to """{"transcript":" A price for the paper. ","people_matches":[]}""",
        ))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val text = ChatMediaApi(Computer(rpc).company("c1")).transcribe(PhoneFile("recording.m4a", "audio/mp4", bytes), 3) {}
        assertEquals("A price for the paper.", text)
        assertEquals("3", channel.params("capture.audio_start").single().word("duration_s"))
        assertEquals("c1", channel.params("capture.audio_finish").single().word("company_id"))
    }
}
