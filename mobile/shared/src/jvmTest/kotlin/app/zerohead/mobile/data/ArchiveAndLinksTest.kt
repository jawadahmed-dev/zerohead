package app.zerohead.mobile.data

import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TableComputer
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.word
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.findLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64
import kotlin.test.*

class ArchiveAndLinksTest {
    @Test
    fun previewAndImportSendTheSameArchiveWithoutAHostPath() = runTest {
        val channel = TableComputer(ANSWERS + mapOf(
            "companies.import_preview" to """{"preview":{"company_name":"Print studio","teams":[],"agents":[],"routines":[],"budgets":[],"memory_page_count":1},"agents":[],"connected_harnesses":[],"warnings":[]}""",
            "companies.import" to """{"company":{"id":"c1","name":"Paper club"}}""",
        ))
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val api = Computer(rpc).start
        val bytes = ByteArray(0x8000 * 2 + 1) { it.toByte() }
        val archive = CompanyBundle.Archive("studio.tar.gz", Base64.encode(bytes))
        val mapping = CompanyMapping(default = "codex", agents = mapOf("writer" to "pi"))
        api.preview(archive, mapping)
        api.import(archive, mapping, "Paper club", false)
        val before = channel.params("companies.import_preview").single()
        val after = channel.params("companies.import").single()
        assertEquals(before["source"], after["source"])
        assertEquals(before["mapping"], after["mapping"])
        val source = after.getValue("source").jsonObject
        assertEquals(setOf("kind", "data"), source.keys)
        assertEquals("archive_base64", source.word("kind"))
        assertContentEquals(bytes, Base64.decode(assertNotNull(source.word("data"))))
        assertTrue(channel.refused.isEmpty(), channel.refused.toString())
    }

    @Test
    fun aNoticeUsesItsCompanyFirstAndNeverFollowsAnOutsideAddress() = runTest {
        val channel = TableComputer(ANSWERS)
        val rpc = RpcClient { channel }
        rpc.start(backgroundScope)
        rpc.state.first { it is ConnectionState.Connected }
        val computer = Computer(rpc)
        val companies = listOf("c1", "c2")
        val task = findLink(computer, companies, Pressed("/tasks/t2?round=1", "c2"))
        assertEquals(Section.TASKS, task.section)
        assertEquals(TaskRoute("t2"), task.route)
        assertEquals("c2", channel.params("tasks.get").single().word("company_id"))
        assertEquals(Section.INBOX, findLink(computer, companies, Pressed("/tasks")).section)
        for (path in listOf("//example.com/tasks/t2", "https://example.com", "/../tasks/t2", "/tasks/%2ft2")) {
            assertEquals(Section.TODAY, findLink(computer, companies, Pressed(path)).section)
        }
        assertEquals(1, channel.params("tasks.get").size)
    }
}
