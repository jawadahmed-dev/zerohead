package app.zerohead.mobile.desktop

import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.Problem
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.TableComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What a server says when it is asked to prove that it wrote the access file. */
internal enum class Proof { RIGHT, WRONG, REFUSED, NOTHING, CLOSES }

/** A server on this computer with the login of `crates/server/src/ws.rs` and [behind] it or nothing, or something else at its address. */
internal class StandIn(private val token: String, private val shows: Proof = Proof.RIGHT, port: Int = 0, private val behind: TableComputer? = null) : AutoCloseable {
    val proofKey = "proof-key-of-$token"

    /** Everything it was sent. */
    val heard = CopyOnWriteArrayList<String>()
    val http = MockWebServer()
    val logins = CopyOnWriteArrayList<String>()
    val sockets = CopyOnWriteArrayList<WebSocket>()

    init {
        repeat(20) { http.enqueue(MockResponse.Builder().webSocketUpgrade(Listener()).build()) }
        http.start(port)
    }

    private inner class Listener : WebSocketListener() {
        private val table by lazy {
            val channel = checkNotNull(behind).again()
            val _ = thread(isDaemon = true) { runBlocking { val _ = channel.receive { mine?.send(it) } } }
            channel
        }
        private var mine: WebSocket? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            mine = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            heard += text
            val asked = Json.parseToJsonElement(text).jsonObject
            val id = asked.getValue("id")
            val method = asked.getValue("method").jsonPrimitive.content
            if (method == "auth.challenge") when (shows) {
                Proof.RIGHT -> webSocket.send("""{"id":$id,"ok":true,"result":{"proof":"${prove(asked.getValue("params").jsonObject.getValue("nonce").jsonPrimitive.content)}"}}""")
                Proof.WRONG -> webSocket.send("""{"id":$id,"ok":true,"result":{"proof":"${"0".repeat(64)}"}}""")
                Proof.REFUSED -> webSocket.send("""{"id":$id,"ok":false,"error":{"code":"invalid_params","message":"unknown method"}}""")
                Proof.NOTHING -> Unit
                Proof.CLOSES -> webSocket.close(1000, null)
            } else if (method == "auth.login") {
                // An event may come before the answer.
                webSocket.send("""{"event":"companies.updated","company_id":null,"data":{}}""")
                val said = asked.getValue("params").jsonObject.getValue("token").jsonPrimitive.content
                logins += said
                if (said == token) webSocket.send("""{"id":$id,"ok":true,"result":{}}""")
                else webSocket.send("""{"id":$id,"ok":false,"error":{"code":"unauthenticated","message":"no"}}""").also { webSocket.close(1008, null) }
            } else if (behind != null) runBlocking { table.send(text) }
            else webSocket.send("""{"id":$id,"ok":true,"result":{"server":{"version":"0.41.0","api_level":89,"min_app_level":1}}}""")
        }
    }

    private fun prove(nonce: String): String =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(proofKey.encodeToByteArray(), "HmacSHA256")) }
            .doFinal("zerohead-access-v1\nhttp://127.0.0.1:${http.port}\n$nonce".encodeToByteArray()).toHexString()

    /** Writes the file by which the app finds it. */
    fun announce(folder: Path, token: String) {
        Files.writeString(folder.resolve("access.json"), """{"version":1,"url":"http://127.0.0.1:${http.port}","token":"$token","proof_key":"$proofKey","server_id":"s1","pid":7}""")
    }

    override fun close() {
        sockets.forEach { it.close(1001, "server_stopping") }
        http.close()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LocalChannelTest {
    private val folder: Path = Files.createTempDirectory("access-test")
    private val http = localHttp()

    @AfterTest
    fun clean() {
        http.close()
        val _ = folder.toFile().deleteRecursively()
    }

    private fun announce(server: StandIn, token: String) = server.announce(folder, token)

    private fun stopAnnouncing() = Files.delete(folder.resolve("access.json"))

    @Test
    fun itFindsTheServerAgainAfterARestart() = runBlocking {
        val access = FileAccess(folder)
        val rpc = RpcClient { openLocal(access, http) }
        val events = CopyOnWriteArrayList<String>()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            val listen = launch { rpc.events.collect { events += it.name } }
            val running = launch { rpc.run() }
            withTimeout(20.seconds) {
                // It is started before zerohead is.
                assertEquals(Problem.NOT_RUNNING, (rpc.state.first { it is ConnectionState.Waiting } as ConnectionState.Waiting).problem)
                val first = StandIn("zha_one").also { announce(it, "zha_one") }
                rpc.state.first { it is ConnectionState.Connected }
                assertEquals(listOf("zha_one"), first.logins.toList())
                assertTrue("companies.updated" in events, "what came before the login is not lost")
                stopAnnouncing()
                first.close()
                rpc.state.first { it is ConnectionState.Waiting }
                val second = StandIn("zha_two").also { announce(it, "zha_two") }
                rpc.state.first { it is ConnectionState.Connected }
                assertEquals(listOf("zha_two"), second.logins.toList())
                running.cancelAndJoin()
                listen.cancelAndJoin()
                second.close()
            }
        }
    }

    @Test
    fun aRefusedTokenIsReadOnceMore() = runBlocking {
        StandIn("zha_new").use { server ->
            announce(server, "zha_old")
            assertEquals(ChannelClosed.NOT_LET_IN, assertFailsWith<ChannelClosed> { openLocal(FileAccess(folder), http) }.code)
            assertEquals(1, server.logins.size, "the same one is not tried again")
            // The server started again between the two looks at the file.
            var asked = 0
            val source = AccessSource { FileAccess(folder).read().also { if (++asked == 1) announce(server, "zha_new") } }
            openLocal(source, http).close()
            assertEquals(listOf("zha_old", "zha_old", "zha_new"), server.logins.toList())
        }
    }

    /** The numbers of `plan/61-build-plan.md` §2. */
    @Test
    fun theProofIsTheOneOfThePlan() {
        val right = "650d3c0b3608781d02b778e17890f9af8cbadce01eff86cf208762860692099f"
        fun proves(url: String = "http://127.0.0.1:4747", key: String? = "key", nonce: String = "0123456789abcdef", proof: String = right) = Access(1, url, "zha_x", proofKey = key).isProof(nonce, proof)
        assertTrue(proves())
        assertFalse(proves(url = "http://127.0.0.1:4748"))
        assertFalse(proves(key = "other"))
        assertFalse(proves(nonce = "0123456789abcdee"))
        assertFalse(proves(proof = right.dropLast(1)))
        assertFalse(proves(proof = ""))
        for (none in listOf(null, "", " ")) assertFalse(proves(key = none))
    }

    /** A server that was killed leaves its file, and then any program can take its address. */
    @Test
    fun somethingElseAtTheAddressIsToldNothing() = runBlocking {
        val nonces = mutableSetOf<String>()
        for (shows in Proof.entries - Proof.RIGHT) StandIn("zha_secret", shows).use { server ->
            announce(server, "zha_secret")
            val why = assertFailsWith<ChannelClosed>("$shows") { openLocal(FileAccess(folder), http, 300.milliseconds) }
            assertEquals(Problem.NOT_OURS, Problem.of(why), "$shows")
            val asked = Json.parseToJsonElement(server.heard.single()).jsonObject
            assertEquals("auth.challenge", asked.getValue("method").jsonPrimitive.content)
            nonces += asked.getValue("params").jsonObject.getValue("nonce").jsonPrimitive.content
            val request = server.http.takeRequest()
            for (sent in server.heard + request.requestLine + request.headers.toString()) for (secret in listOf("zha_secret", server.proofKey)) assertFalse(secret in sent, "$shows: $sent")
        }
        assertEquals(4, nonces.size, "a new one for each connection")
        assertTrue(nonces.all { it.matches(Regex("[!-~]{16,128}")) })
        // It does not even speak like a server.
        MockWebServer().use { page ->
            page.enqueue(MockResponse.Builder().code(200).body("hello").build())
            page.start()
            Files.writeString(folder.resolve("access.json"), """{"version":1,"url":"http://127.0.0.1:${page.port}","token":"zha_secret","proof_key":"k"}""")
            assertEquals(ChannelClosed.NOT_OURS, assertFailsWith<ChannelClosed> { openLocal(FileAccess(folder), http) }.code)
        }
    }

    @Test
    fun aServerFromBeforeTheProofIsNotEvenAsked() = runBlocking {
        StandIn("zha_secret").use { server ->
            Files.writeString(folder.resolve("access.json"), """{"version":1,"url":"http://127.0.0.1:${server.http.port}","token":"zha_secret"}""")
            assertEquals(Problem.NO_PROOF, Problem.of(assertFailsWith<ChannelClosed> { openLocal(FileAccess(folder), http) }))
            assertEquals(0, server.http.requestCount)
        }
    }

    @Test
    fun theTokenOnlyGoesToThisComputer() = runBlocking {
        fun at(url: String) = Access(1, url, "zha_secret").socket
        assertEquals("ws://127.0.0.1:4750/ws", at("http://127.0.0.1:4750"))
        assertEquals("ws://localhost:4750/ws", at("http://localhost:4750/"))
        for (url in listOf("http://10.0.0.4:4750", "https://127.0.0.1:4750", "http://127.0.0.1.evil.example:4750", "http://me@127.0.0.1:4750", "http://127.0.0.1", "nonsense")) assertNull(at(url), url)
        assertEquals(ChannelClosed.NOT_LET_IN, assertFailsWith<ChannelClosed> { openLocal({ Access(1, "http://10.0.0.4:1", "zha_x") }, http) }.code)
        assertTrue("secret" !in Access(1, "http://127.0.0.1:1", "zha_secret").toString())
        // A server that was killed leaves its file behind.
        Files.writeString(folder.resolve("access.json"), """{"version":1,"url":"http://127.0.0.1:1","token":"zha_x","proof_key":"k"}""")
        assertEquals(ChannelClosed.NOT_RUNNING, assertFailsWith<ChannelClosed> { openLocal(FileAccess(folder), http) }.code)
    }

    @Test
    fun theDataFolderIsWhereZeroheadHasIt() {
        val home = Path.of("/home/jo")
        fun folder(os: Os, vararg set: Pair<String, String>) = dataFolder(mapOf(*set)::get, os, home)?.toString()?.replace('\\', '/')
        assertEquals("/data", folder(Os.LINUX, "ZEROHEAD_HOME" to "/data"))
        assertEquals("/home/jo/.local/share/zerohead", folder(Os.LINUX))
        assertEquals("/x/zerohead", folder(Os.LINUX, "XDG_DATA_HOME" to "/x"))
        assertEquals("/home/jo/.local/share/zerohead", folder(Os.LINUX, "XDG_DATA_HOME" to "relative"))
        assertEquals("/home/jo/Library/Application Support/zerohead", folder(Os.MAC))
        assertEquals("/local/zerohead", folder(Os.WINDOWS, "LOCALAPPDATA" to "/local"))
        assertNull(folder(Os.WINDOWS))
    }

    private val access = """{"version":1,"url":"http://127.0.0.1:4750","token":"zha_w"}"""

    /** Windows, whose `wsl.exe` answers from this. Everything it was asked goes to [asked]. */
    private fun windows(names: List<String>, running: List<String>, with: Set<String>, asked: MutableList<String> = mutableListOf()) = Programs { command ->
        asked += command.joinToString(" ")
        fun list(of: List<String>) = of.joinToString("") { "$it\r\n" }.toByteArray(Charsets.UTF_16LE)
        when {
            "--running" in command -> list(running)
            "-l" in command -> list(names)
            command[2] in with -> "Welcome to Linux\n$access\n".encodeToByteArray()
            else -> ByteArray(0)
        }
    }

    private fun look(programs: Programs, own: Path = folder): List<String> = runBlocking {
        var last = emptyList<Place>()
        LocalFinder(own, Os.WINDOWS, programs).look { last = it }
        last.map { "${it.name}, ${it.note}" }
    }

    @Test
    fun wslIsAskedOnWindows() {
        assertEquals(listOf("Ubuntu-24.04", "Debian"), WslAccess.names("Ubuntu-24.04\r\nDebian\r\ndocker-desktop\r\n\r\n".toByteArray(Charsets.UTF_16LE)))
        assertEquals(listOf("Ubuntu"), WslAccess.names("\uFEFFUbuntu\r\n".encodeToByteArray()))
        val asked = mutableListOf<String>()
        assertEquals(listOf("Ubuntu, Linux on this computer"), look(windows(listOf("Ubuntu", "Debian"), listOf("Ubuntu"), setOf("Ubuntu"), asked)))
        assertTrue(asked.none { "Debian" in it }, "one that is switched off is left alone")
        assertTrue(asked.any { it.startsWith("wsl.exe -d Ubuntu -e sh -lc ") && "~/.local/bin/zerohead access --json" in it })
        // Only when nothing answers is one started that may have it.
        assertEquals(listOf("Debian, Linux on this computer"), look(windows(listOf("Ubuntu", "Debian"), listOf("Ubuntu"), setOf("Debian"))))
        // Without WSL there is no such program.
        assertEquals(emptyList(), look(Programs { null }))
        Files.writeString(folder.resolve("access.json"), access)
        assertEquals(listOf("This computer, Windows", "Ubuntu, Linux on this computer"), look(windows(listOf("Ubuntu"), listOf("Ubuntu"), setOf("Ubuntu"))))
    }

    @Test
    fun whatTheAppKeepsIsThereAgainAndOnlyForThisUser() = runBlocking {
        val before = System.getProperty("os.name")
        DesktopPlatform(folder, "0.41.0").use { app ->
            app.settings.set("zerohead.theme", "dark")
            app.secrets.set("sign-in", "secret")
            app.deviceKeys.loadOrCreate()
        }
        DesktopPlatform(folder, "0.41.0").use { app ->
            assertEquals("dark", app.settings.get("zerohead.theme"))
            assertEquals("secret", app.secrets.get("sign-in"))
            val key = app.deviceKeys.loadOrCreate()
            val other = app.zerohead()
            assertTrue(key.agree(other.publicKey).contentEquals(other.agree(key.publicKey)))
        }
        if (!before.startsWith("Windows")) for (name in listOf("settings.json", "secrets.json", "device-key.json")) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(name))), name)
        }
    }

    @Suppress("UnusedReceiverParameter")
    private suspend fun DesktopPlatform.zerohead() = app.zerohead.mobile.crypto.Crypto.ephemeralKey()
}
