package app.zerohead.mobile.shared

import java.net.Socket
import java.net.URI
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageTest {
    @Test
    fun review3_theMakerIsOneBoundedLine() {
        assertEquals("Made by an agent", pageMaker("\u202e\n"))
        assertEquals("Made by your agent Ada", pageMaker("\u202eAda\n"))
        assertEquals("Made by your agent " + "a".repeat(47) + "…", pageMaker("a".repeat(100)))
    }

    @Test
    fun allFacesComeFromTheViewerItself() {
        assertEquals(10, Regex("data:font/woff2;base64,").findAll(PAGE_VIEWER).count())
        assertFalse("./fonts/" in PAGE_VIEWER)
        for (face in listOf("Figtree", "Anton", "Bricolage Grotesque", "IBM Plex Mono")) {
            assertTrue("font-family: \"$face\"" in PAGE_VIEWER)
        }
    }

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
            val maker = pageMaker("Ada </header>")
            val page = offlinePage(source, dark, printed, maker)
            assertFalse(maker in page)
            assertTrue(Base64.encode(maker.encodeToByteArray()) in page)
            assertTrue(page.contains("<html translate=\"no\""))
            assertTrue(page.contains("<iframe translate=\"no\""))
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
    fun onlyTheExactAddressCanReadAPageWhileItIsKept() {
        PageServer().use { server ->
            val viewer = offlinePage("<p>Sample</p>".encodeToByteArray(), false, false)
            val uri = URI(server.add(viewer))
            assertEquals("127.0.0.1", uri.host)
            assertTrue(Regex("/[0-9a-f]{32}").matches(uri.path))
            fun request(method: String = "GET", path: String = uri.path, host: String = uri.authority, end: String = "\r\n\r\n") =
                Socket(uri.host, uri.port).use { socket ->
                    socket.soTimeout = 5000
                    socket.getOutputStream().write("$method $path HTTP/1.1\r\nHost: $host$end".encodeToByteArray())
                    socket.getInputStream().bufferedReader().readText()
                }
            val response = request()
            assertEquals(viewer, response.substringAfter("\r\n\r\n"))
            val headers = response.substringBefore("\r\n\r\n")
            assertEquals(viewer, request(end = "\r\nCookie: other=" + "x".repeat(24000) + "\r\n\r\n").substringAfter("\r\n\r\n"))
            for (header in listOf("200 OK", "Cache-Control: no-store", "Content-Security-Policy: default-src 'none'", "Referrer-Policy: no-referrer",
                "X-Content-Type-Options: nosniff", "Cross-Origin-Opener-Policy: same-origin", "frame-ancestors 'none'")) assertTrue(header in headers)
            for (bad in listOf(request("POST"), request("HEAD"), request(path = uri.path + "?x"), request(host = "localhost:${uri.port}"),
                request(host = ""), request(host = uri.authority + "\r\nHost: other"), request(end = "\r\nX: " + "x".repeat(32768) + "\r\n\r\n"), request(end = ""))) {
                assertTrue(bad.startsWith("HTTP/1.1 404"))
                assertTrue(bad.substringAfter("\r\n\r\n").isEmpty())
            }
            val newer = List(12) { server.add(viewer) }
            assertEquals(12, newer.distinct().size)
            assertTrue(request().startsWith("HTTP/1.1 404"))
            assertTrue(request(path = URI(newer.last()).path).startsWith("HTTP/1.1 200"))
        }
    }
}
