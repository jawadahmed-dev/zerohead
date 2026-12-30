package app.zerohead.mobile.shared

import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageTest {
    @Test
    fun thePhoneCanLoadTheViewerButNotAnOutsideResource() {
        assertTrue(localPageResource("data"))
        assertTrue(localPageResource("about"))
        for (scheme in listOf(null, "", "content", "file", "http", "https", "intent", "blob", "javascript")) {
            assertFalse(localPageResource(scheme))
        }
    }

    @Test
    fun losingTheRendererIsHandledAndOnlyEndsThatView() {
        val renderer = PageRenderer()
        assertTrue(renderer.stopped())
        assertTrue(renderer.gone)
        assertFalse(PageRenderer().gone)
    }

    @Test
    fun aPageCannotWriteIntoTheViewer() {
        val source = "</script><base href='https://example.org'><script>location='file:///secret'</script>".encodeToByteArray()
        for (dark in listOf(false, true)) for (printed in listOf(false, true)) {
            val page = offlinePage(source, dark, printed)
            assertFalse(page.contains("example.org"))
            assertTrue(page.contains(Base64.encode(source)))
            assertTrue(page.contains("sandbox=\"allow-scripts\""))
            assertTrue(page.contains("connect-src 'none'"))
            assertTrue(page.contains("data-theme=\"${if (dark) "dark" else "light"}\""))
            assertTrue(page.contains("data-design=\"${if (printed) "photocopy" else "ashfall"}\""))
        }
        assertFailsWith<IllegalArgumentException> { offlinePage(ByteArray(524289), false, false) }
    }

    @Test
    fun theNextStartRemovesOnlyOurCopies() {
        val home = Files.createTempDirectory("page-test")
        try {
            val viewer = offlinePage("<p>Sample</p>".encodeToByteArray(), false, false)
            val copy = pageCopy(home, viewer)
            val other = Files.writeString(copy.resolveSibling("another.html"), "unchanged")
            assertEquals(viewer, Files.readString(copy))
            clearPageCopies(home)
            assertFalse(Files.exists(copy))
            assertEquals("unchanged", Files.readString(other))
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}
