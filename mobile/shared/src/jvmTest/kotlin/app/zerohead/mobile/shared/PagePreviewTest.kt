@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.CHAT
import app.zerohead.mobile.desktop.openAda
import app.zerohead.mobile.desktop.openDesk
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.TestLook
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

class PagePreviewTest {
    private val size = PageSize(300, 600, 15, false, false)
    private fun png(width: Int, height: Int) = ByteArrayOutputStream().also {
        assertTrue(ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", it))
    }.toByteArray()

    @Test
    fun requestsTakeTurnsAndKeepOnlyTheMatchingSizeAndLook() = runBlocking {
        val opening = PageOpening()
        var active = 0
        val calls = mutableListOf<PageSize>()
        val painter = PagePainter { _, shape ->
            calls += shape
            assertEquals(1, ++active)
            yield()
            active--
            png(shape.pixels, 24)
        }
        suspend fun draw(id: String, shape: PageSize) = opening.picture(id, shape, painter) { byteArrayOf(1) }
        val ten = List(10) { async { draw("$it", size) } }.awaitAll()
        assertTrue(ten.all { it?.height == 24 })
        assertTrue(ten.first() === draw("0", size))
        assertEquals(10, calls.size)
        for (shape in listOf(size.copy(text = 18), size.copy(printed = true), size.copy(dark = true), size.copy(width = 302))) {
            draw("0", shape)
            assertEquals(shape, calls.last())
        }
        opening.close()
    }

    @Test
    fun leavingCancelsTheDrawingButFailureStaysUntilReopening() = runBlocking {
        val opening = PageOpening()
        val entered = CompletableDeferred<Unit>()
        val waiting = async { opening.picture("a", size, PagePainter { _, _ -> entered.complete(Unit); awaitCancellation() }) { byteArrayOf(1) } }
        entered.await()
        waiting.cancelAndJoin()
        assertNull(opening.height("a", size))
        var times = 0
        val broken = PagePainter { _, _ -> times++; byteArrayOf(0) }
        for (session in listOf(opening, opening, PageOpening())) assertNull(session.picture("a", size, broken) { byteArrayOf(1) })
        assertEquals(2, times)
        for (bad in listOf(png(599, 1), png(600, 8001), ByteArray(100))) {
            assertFailsWith<IllegalArgumentException> { checkedPicture(bad, size) }
        }
    }

    @Test
    fun theHelperMayBeMissingCrashHangOrGiveBackRubbish() = runBlocking {
        if (java.io.File.separator != "/") return@runBlocking
        val opening = PageOpening()
        val commands = listOf(listOf("/missing/zerohead-page"), listOf("/bin/false"), listOf("/bin/sh", "-c", "printf rubbish"))
        for (cmd in commands) assertNull(opening.picture(cmd.toString(), size, DesktopPainter(cmd)) { byteArrayOf(1) })
        val hang = DesktopPainter(listOf("/bin/sh", "-c", "read line; read more"))
        assertNull(withTimeoutOrNull(500) { hang.draw(byteArrayOf(1), size) })
    }

    private val timeline = """<style>article{border-left:3px solid var(--accent);padding-left:18px}small{color:var(--muted)}h3{margin:4px 0 18px}</style>
        <article><small>Monday · 8 June</small><h3>Confirm the order</h3>
        <small>Wednesday · 10 June</small><h3>Pack the samples</h3>
        <small>Friday · 12 June</small><h3>Deliver to the shop</h3></article>""".encodeToByteArray()

    private fun answers(count: Int): Map<String, String> {
        val cards = (1..count).joinToString(",") { i ->
            """{"seq":$i,"kind":"card","at":$NOW,"card":{"id":"b$i","company_id":"c1","kind":"page","status":"active","created_at":$NOW,"payload":{"title":"Order $i","about":"Three dates for the samples"}}}"""
        }
        return CHAT + mapOf(
            "connect.status" to CHAT.getValue("connect.status").replace("\"api_level\":89", "\"api_level\":90"),
            "bot_chats.entries" to """{"has_before":false,"entries":[$cards],"chat":{"task_id":"ch1","agent_id":"a1","title":"Ada","is_main":true,"generation":4,"last_seq":$count,"last_read_seq":$count,"state":"done"}}""",
            "ui_blocks.read_page" to """{"mime_type":"application/octet-stream","offset":0,"total_bytes":${timeline.size},"bytes_read":${timeline.size},"done":true,"data_base64":"${Base64.encode(timeline)}"}""",
        )
    }

    @Test
    fun theMiddleMessageStaysInPlaceWhenAPictureArrivesOnEitherSide() {
        for (page in listOf(2, 6)) runDesktopComposeUiTest(400, 600) {
            val list = LazyListState(1, 0)
            val wait = CompletableDeferred<Unit>()
            val painter = PagePainter { _, shape -> wait.await(); png(shape.pixels, 120) }
            setContent {
                CompositionLocalProvider(LocalPagePainter provides painter) {
                    PageConversation(list) {
                        LazyColumn(state = list, reverseLayout = true) {
                            items(12) { i ->
                                Box(Modifier.height(90.dp).testTag("line$i"))
                                if (i == page) PagePreview("example", false, false, 15) { byteArrayOf(1) }
                            }
                        }
                    }
                }
            }
            fun middle() = onNodeWithTag("line4").fetchSemanticsNode().positionInRoot.y
            val before = middle()
            wait.complete(Unit)
            waitUntil("a picture", 5000) { onAllNodes(hasTestTag("page-picture"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(before, middle(), "picture at $page")
        }
    }

    @Test
    fun scrollingOffTheScreenStopsTheWebView() = runDesktopComposeUiTest(400, 600) {
        val list = LazyListState()
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val painter = PagePainter { _, _ ->
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
        setContent {
            CompositionLocalProvider(LocalPagePainter provides painter) {
                PageConversation(list) {
                    LazyColumn(state = list, reverseLayout = true) {
                        item { PagePreview("example", false, false, 15) { byteArrayOf(1) } }
                        items(30) { Box(Modifier.height(100.dp)) }
                    }
                }
            }
        }
        waitUntil("started", 5000) { started.isCompleted }
        runOnUiThread { list.requestScrollToItem(20) }
        waitUntil("cancelled", 5000) { stopped.isCompleted }
    }

    @Test
    fun onePictureInTheChatInEachLight() {
        val program = System.getenv("ZEROHEAD_PAGE_TEST") ?: return
        for (look in TestLook.entries) openDesk(answers(1), look, painter = DesktopPainter(listOf(program))) {
            openAda()
            see("Three dates for the samples")
            waitFor("a local picture") { ui.onAllNodes(hasTestTag("page-picture"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            picture("timeline-${look.name.lowercase()}")
            assertTrue(enabled("Open in browser"))
        }
    }

    @Test
    fun tenPagesInTheChat() {
        val program = System.getenv("ZEROHEAD_PAGE_TEST") ?: return
        val helper = DesktopPainter(listOf(program))
        val completed = java.util.concurrent.atomic.AtomicInteger()
        val painter = PagePainter { source, shape -> helper.draw(source, shape)?.also { completed.incrementAndGet() } }
        val self = ProcessHandle.current()
        fun sample(label: String) {
            val runtime = Runtime.getRuntime()
            val cpu = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
            val rss = java.io.File("/proc/self/status").takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("VmRSS:") }
            println("Page trial $label: heap ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} MiB, $rss, CPU ${cpu.processCpuTime / 1000000} ms, children ${self.children().count()}")
        }
        openDesk(answers(10), height = 4200, painter = painter) {
            sample("before")
            openAda()
            waitFor("first page") { completed.get() > 0 }
            sample("during")
            ui.waitUntil("ten pictures", 100_000) { completed.get() == 10 }
            ui.waitForIdle()
            sample("after")
            assertEquals(10, computer.params("ui_blocks.read_page").size)
            assertTrue(self.descendants().noneMatch { it.info().command().orElse("").contains("zerohead-page") })
        }
        System.gc()
        sample("closed")
        // Measure CPU over an idle interval outside Compose's virtual clock.
        java.util.concurrent.CompletableFuture.runAsync({ sample("idle after 2s") },
            java.util.concurrent.CompletableFuture.delayedExecutor(2, java.util.concurrent.TimeUnit.SECONDS)).join()
    }
}
