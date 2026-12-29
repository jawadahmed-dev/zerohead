package app.zerohead.mobile.presence

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.platform.SigningRefused.Reason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.encoding.Base64
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeLines
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val GOOD = "a good password"

class DesktopSigningKeysTest {
    private val folder: Path = Files.createTempDirectory("presence")
    private val one = "zerohead-trust-v1\u0000one".encodeToByteArray()
    private val two = "zerohead-trust-v1\u0000two".encodeToByteArray()
    private val secret = ByteArray(32) { 7 }
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val keyFile = folder.resolve("approval-key")

    @AfterTest
    fun clean() {
        val _ = folder.toFile().deleteRecursively()
    }

    private fun script(vararg lines: String) = folder.resolve("script").writeLines(lines.toList())

    private fun heard(): List<String> = folder.resolve("heard").let { if (it.exists()) it.readLines() else emptyList() }

    private fun store(quick: Duration = 1.minutes, person: Duration = 1.minutes, fresh: Duration = 1.minutes, window: Long = 0): DesktopSigningKeys {
        // The stand-in and Kotlin's own library. Gradle's test process has another class path of its own.
        val classes = listOf(DesktopSigningKeysTest::class, Unit::class).joinToString(File.pathSeparator) { Path.of(it.java.protectionDomain.codeSource.location.toURI()).toString() }
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command = listOf(java, "-XX:TieredStopAtLevel=1", "-cp", classes, "app.zerohead.mobile.presence.StandInHelperKt", folder.toString())
        return DesktopSigningKeys(keyFile, PresenceHelper(command, quick = quick, checking = quick, person = person, fresh = fresh), window = { window })
    }

    private suspend fun public() = base64.encode(Crypto.signingKey(secret).publicKey)

    private suspend fun known(way: String) = """{"id":1,"outcome":"ok","ways":["$way"],"key":{"public_key":"${public()}","way":"$way","ready":true,"wait_seconds":0,"problem":null}}"""

    private suspend fun signed(vararg messages: ByteArray, id: Int = 1): String {
        val signatures = messages.map { "\"${base64.encode(Crypto.signingKey(secret).sign(it))}\"" }
        return """{"id":$id,"outcome":"ok","signatures":$signatures}"""
    }

    /** Types [answers] into the questions as they come, and gives what was asked. */
    private suspend fun <T> CoroutineScope.typing(store: DesktopSigningKeys, vararg answers: String?, block: suspend () -> T): Pair<T, List<String?>> {
        val troubles = mutableListOf<String?>()
        val left = answers.toMutableList()
        val person = launch {
            store.password.question.filterNotNull().collect {
                troubles += it.trouble
                it.answer(left.removeFirst())
            }
        }
        try {
            return block() to troubles
        } finally {
            person.cancelAndJoin()
        }
    }

    private suspend fun loaded(store: DesktopSigningKeys, way: String, vararg then: String): SigningKey {
        script(known(way), *then)
        return store.loadOrCreate("Approve Laptop")
    }

    private suspend fun refusal(block: suspend () -> Unit): Reason = assertFailsWith<SigningRefused> { block() }.reason

    @Test
    fun oneQuestionOfTheSystemSignsAll() = runBlocking {
        val store = store(window = 77)
        val key = loaded(store, "windows_hello", signed(one, two))
        assertContentEquals(Crypto.signingKey(secret).publicKey, key.publicKey)
        assertEquals(2, key.signAll(listOf(one, two)).size)
        val asked = heard().map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(listOf("status", "sign"), asked.map { it.getValue("command").jsonPrimitive.content })
        assertEquals("approve Laptop", asked[1].getValue("reason").jsonPrimitive.content)
        assertEquals("77", asked[1].getValue("window").jsonPrimitive.content)
        assertEquals(2, asked[1].getValue("messages").jsonArray.size)
        assertEquals(emptyList(), key.signAll(emptyList()))
        assertEquals(2, heard().size, "nothing to sign asks nobody")
    }

    @Test
    fun aNameInTheReasonCannotTurnTheWordsAround() = runBlocking {
        val store = store()
        script(known("touch_id"), signed(one))
        val _ = store.loadOrCreate("Approve \u202eevil\n\u200bname" + "x".repeat(300)).sign(one)
        val reason = Json.parseToJsonElement(heard()[1]).jsonObject.getValue("reason").jsonPrimitive.content
        assertTrue(reason.startsWith("approve evilname"))
        assertEquals(200, reason.length)
    }

    @Test
    fun howItAsks() = runBlocking {
        val store = store()
        val none = """{"id":1,"outcome":"ok","ways":["windows_hello","password"],"key":null}"""
        // A key made with a password stays one when Windows Hello is set up later.
        val old = known("password").replace("\"ways\":[\"password\"]", "\"ways\":[\"windows_hello\",\"password\"]")
        script(none, old, known("mac_password"), """{"id":1,"outcome":"ok","ways":["password"],"key":null}""")
        assertEquals(Confirmation.WINDOWS_HELLO, store.asks())
        assertEquals(Confirmation.PASSWORD, store.asks())
        assertEquals(Confirmation.TOUCH_ID, store.asks())
        assertEquals(Confirmation.PASSWORD, store.asks())
    }

    @Test
    fun aNewPasswordIsChosenOnceItIsGoodEnough() = runBlocking {
        val store = store()
        script("""{"id":1,"outcome":"ok","ways":["password"],"key":null}""", """{"id":1,"need":"password"}""", """{"id":1,"outcome":"ok","public_key":"${public()}","way":"password"}""")
        val (key, troubles) = typing(store, "short", "two lines\nof words", GOOD) {
            store.loadOrCreate("Make this computer your first device")
        }
        assertEquals(65, key.publicKey.size)
        assertEquals(listOf(null, "Use at least 10 characters.", "Use only characters that you can type in one line."), troubles)
        assertEquals(GOOD, heard()[2])
        // It is a line of its own, never a field.
        assertFalse(heard()[1].contains(GOOD))
    }

    @Test
    fun aNoToTheNewPasswordMakesNothing() = runBlocking {
        val store = store()
        script("""{"id":1,"outcome":"ok","ways":["password"],"key":null}""")
        val _ = typing(store, null) { assertEquals(Reason.SAID_NO, refusal { val _ = store.loadOrCreate("why") }) }
        assertEquals(1, heard().size)
    }

    @Test
    fun thePasswordIsWhatIsLeftWhenHelloCannot() = runBlocking {
        val store = store()
        script(
            """{"id":1,"outcome":"ok","ways":["windows_hello","password"],"key":null}""",
            """{"id":1,"outcome":"unavailable"}""",
            """{"id":1,"need":"password"}""",
            """{"id":1,"outcome":"ok","public_key":"${public()}","way":"password"}""",
        )
        val (key, _) = typing(store, GOOD) { store.loadOrCreate("why") }
        script("""{"id":1,"need":"password"}""", signed(one))
        val (signature, _) = typing(store, GOOD) { key.sign(one) }
        assertEquals(64, signature.size)
    }

    @Test
    fun aWrongPasswordIsAskedAgainAndAWaitIsSaid() = runBlocking {
        val store = store()
        val key = loaded(
            store, "password",
            """{"id":1,"need":"password"}""", """{"id":1,"outcome":"wrong_password","wait_seconds":0}""",
            """{"id":2,"need":"password"}""", """{"id":2,"outcome":"wrong_password","wait_seconds":30}""",
            """{"id":3,"outcome":"locked","wait_seconds":120}""",
            """{"id":4,"need":"password"}""", signed(one, id = 4),
        )
        val (_, troubles) = typing(store, "wrong password", "wrong password", "typed too early", GOOD) { key.sign(one) }
        assertEquals(
            listOf(
                null,
                "That is not the approval password. Try again.",
                "That is not the approval password. Wait 30 seconds, then try again.",
                "There were too many wrong tries. Wait 2 minutes, then try again.",
            ),
            troubles,
        )
        assertEquals(1, heard().count { it == GOOD })
        assertFalse(heard().contains("typed too early"), "it is not kept for later")
        assertNull(store.password.question.value)
    }

    @Test
    fun theWordsOfTheHelper() = runBlocking {
        val store = store()
        for ((said, reason) in listOf(
            "\"cancelled\"" to Reason.SAID_NO,
            "\"unavailable\"" to Reason.NOT_SET_UP,
            "\"locked\"" to Reason.FAILED,
            "\"failed\",\"detail\":\"gone\"" to Reason.GONE,
            "\"failed\",\"detail\":\"damaged\"" to Reason.GONE,
            "\"failed\",\"detail\":\"system\"" to Reason.FAILED,
            "\"something new\"" to Reason.FAILED,
        )) {
            val key = loaded(store, "windows_hello", """{"id":1,"outcome":$said}""")
            assertEquals(reason, refusal { val _ = key.sign(one) }, said)
        }
        script("""{"id":1,"outcome":"ok","ways":["password"],"key":{"public_key":null,"way":null,"ready":false,"wait_seconds":0,"problem":"damaged"}}""")
        assertEquals(Reason.GONE, refusal { val _ = store.loadOrCreate("why") })
    }

    private suspend fun CoroutineScope.made(store: DesktopSigningKeys, signOnce: Boolean = true): SigningKey {
        script(
            """{"id":1,"outcome":"ok","ways":["password"],"key":null}""", """{"id":1,"need":"password"}""",
            """{"id":1,"outcome":"ok","public_key":"${public()}","way":"password","sign_once":$signOnce}""",
        )
        return typing(store, GOOD) { store.loadOrCreate("why") }.first
    }

    /** An ended program is there for a moment longer. */
    private suspend fun waitForHelpers(count: Int) = withTimeout(20.seconds) {
        while (ProcessHandle.current().children().filter { it.isAlive }.count() != count.toLong()) delay(20)
    }

    @Test
    fun aNewKeySignsOnceInTheSameProgram() = runBlocking {
        val store = store()
        waitForHelpers(0)
        val key = made(store)
        waitForHelpers(1)
        script(signed(one, id = 2))
        val _ = key.sign(one)
        waitForHelpers(0)
        // The second signature starts the program again, and it asks.
        script("""{"id":1,"need":"password"}""", signed(one))
        assertEquals(listOf(null), typing(store, GOOD) { key.sign(one) }.second)
        // So does another object of the same key.
        val again = made(store).let { loaded(store, "password", """{"id":1,"need":"password"}""", signed(one)) }
        assertEquals(listOf(null), typing(store, GOOD) { again.sign(one) }.second)
    }

    @Test
    fun aNewKeyAsksWhenItsTimeIsOver() = runBlocking {
        val store = store(fresh = 300.milliseconds)
        val key = made(store)
        waitForHelpers(0)
        script("""{"id":1,"need":"password"}""", signed(one))
        assertEquals(listOf(null), typing(store, GOOD) { key.sign(one) }.second)
        // The program did not keep the key, as on a Mac.
        val other = made(store(), signOnce = false)
        waitForHelpers(0)
        script(signed(one))
        val _ = other.sign(one)
    }

    @Test
    fun aKeyNobodyHoldsEndsTheProgram() = runBlocking {
        made(store()).also { assertEquals(65, it.publicKey.size) }
        waitForHelpers(1)
        val collecting = launch(Dispatchers.Default) {
            while (true) {
                System.gc()
                delay(50)
            }
        }
        waitForHelpers(0)
        collecting.cancelAndJoin()
    }

    @Test
    fun aForgottenPasswordIsAKeyThatIsGone() = runBlocking {
        val store = store()
        val key = loaded(store, "password", """{"id":1,"need":"password"}""")
        val person = launch { store.password.question.filterNotNull().collect { it.forgotten() } }
        assertEquals(Reason.GONE, refusal { val _ = key.sign(one) })
        person.cancelAndJoin()
    }

    @Test
    fun aHelperThatAnswersNonsense() = runBlocking {
        val store = store()
        for (nonsense in listOf(
            "DIE", "", "hello", "[]", """{"id":1}""", """{"id":2,"outcome":"ok"}""", """{"id":1,"outcome":"ok"}""",
            """{"id":1,"outcome":"ok","signatures":["AAAA"]}""", """{"id":1,"outcome":"ok","signatures":["not base64!"]}""",
            signed(two), "x".repeat(70_000),
        )) {
            val key = loaded(store, "windows_hello", nonsense)
            assertEquals(Reason.FAILED, refusal { val _ = key.sign(one) }, nonsense.take(60))
        }
        script("""{"id":1,"outcome":"ok","ways":["a new way"],"key":null}""")
        assertEquals(Reason.FAILED, refusal { val _ = store.asks() })
    }

    @Test
    fun aHelperThatHangsOrIsNotThere() = runBlocking {
        script("HANG")
        assertEquals(Reason.FAILED, refusal { val _ = store(quick = 3.seconds).asks() })
        val key = loaded(store(person = 3.seconds), "windows_hello", "HANG")
        assertEquals(Reason.SAID_NO, refusal { val _ = key.sign(one) }, "the question ran out")
        for (missing in listOf(PresenceHelper(null as Path?), PresenceHelper(folder.resolve("nothing")))) {
            assertEquals(Reason.FAILED, refusal { val _ = DesktopSigningKeys(keyFile, missing).asks() })
        }
    }

    @Test
    fun cancellingEndsTheHelper() = runBlocking {
        val key = loaded(store(), "windows_hello", "HANG")
        val before = ProcessHandle.current().children().toList().toSet()
        val signing = launch(Dispatchers.Default) { val _ = key.sign(one) }
        withTimeout(1.minutes) { while (heard().size < 2) delay(20) }
        val helper = ProcessHandle.current().children().toList().single { it !in before }
        withTimeout(10.seconds) { signing.cancelAndJoin() }
        withTimeout(10.seconds) { while (helper.isAlive) delay(20) }
    }

    @Test
    fun cancellingTakesThePasswordQuestionAway() = runBlocking {
        val store = store()
        val key = loaded(store, "password", """{"id":1,"need":"password"}""")
        val shown = CompletableDeferred<Unit>()
        val watching = launch { store.password.question.filterNotNull().collect { val _ = shown.complete(Unit) } }
        val signing = launch { val _ = key.sign(one) }
        withTimeout(1.minutes) { shown.await() }
        signing.cancelAndJoin()
        assertNull(store.password.question.value)
        watching.cancelAndJoin()
    }

    @Test
    fun deletingTakesTheFileInAnyCase() = runBlocking {
        for (said in listOf("""{"id":1,"outcome":"failed","detail":"file"}""", "DIE")) {
            keyFile.writeText("{}")
            script(said)
            store().delete()
            assertFalse(keyFile.exists())
        }
        assertTrue(heard().last().contains("forget"))
    }

    /** With the real program: `ZEROHEAD_PRESENCE=<path to zerohead-presence>` in the environment. */
    @Test
    fun theRealHelperWithAPassword() = runBlocking {
        val program = System.getenv("ZEROHEAD_PRESENCE") ?: return@runBlocking println("Skipped: ZEROHEAD_PRESENCE is not set.")
        val store = DesktopSigningKeys(keyFile, PresenceHelper(Path.of(program)))
        // Elsewhere it would put a question of the system on the screen.
        if (!System.getProperty("os.name").startsWith("Linux")) return@runBlocking println("Skipped: only on Linux.")
        assertEquals(Confirmation.PASSWORD, store.asks())
        // Once for making it and signing the first time.
        val (key, _) = typing(store, GOOD) { store.loadOrCreate("Try it").also { val _ = it.sign(one) } }
        assertFalse(keyFile.readText().contains(GOOD))
        val (signatures, troubles) = typing(store, "a wrong password", GOOD) { store.loadOrCreate("Try it").signAll(listOf(one, two)) }
        assertEquals(listOf(null, "That is not the approval password. Try again."), troubles)
        assertTrue(Crypto.verifyEs256(key.publicKey, two, signatures[1]))
        store.delete()
        assertFalse(keyFile.exists())
    }
}
