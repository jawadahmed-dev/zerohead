package app.zerohead.mobile

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.concat
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.openWebPush
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.lib.readNotice
import app.zerohead.mobile.lib.safePath
import app.zerohead.mobile.lib.unreadableNotice
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The example of RFC 8291, section 5. */
internal object PushExample {
    val key = KnownKey(
        "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94".fromBase64Url(),
        "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4".fromBase64Url(),
    )
    val auth = "BTBZMqHH6r4Tts7J_aSIgg".fromBase64Url()
    const val MESSAGE = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN"
}

/** Seals [text] as a computer does (RFC 8291), for what the phone gave it. */
internal suspend fun sealWebPush(text: String, phoneKey: ByteArray, auth: ByteArray): String {
    val sender = Crypto.ephemeralKey()
    val salt = ByteArray(16) { it.toByte() }
    val shared = Crypto.hmacSha256(auth, sender.agree(phoneKey))
    val secret = Crypto.hmacSha256(shared, concat("WebPush: info\u0000".encodeToByteArray(), phoneKey, sender.publicKey, byteArrayOf(1)))
    val keys = Crypto.hmacSha256(salt, secret)
    suspend fun derive(name: String, size: Int) = Crypto.hmacSha256(keys, "Content-Encoding: $name\u0000\u0001".encodeToByteArray()).copyOf(size)
    val sealed = Crypto.aesGcmSeal(derive("aes128gcm", 16), derive("nonce", 12), ByteArray(0), text.encodeToByteArray() + 2)
    return concat(salt, byteArrayOf(0, 0, 16, 0, 65), sender.publicKey, sealed).toBase64Url()
}

class WebPushTest {
    @Test
    fun opensTheExampleOfTheStandard() = runTest {
        val text = openWebPush(PushExample.MESSAGE.fromBase64Url(), PushExample.key, PushExample.auth).decodeToString()
        assertEquals("When I grow up, I want to be a watermelon", text)
    }

    @Test
    fun opensNothingThatWasChangedOrIsForAnother() = runTest {
        val message = PushExample.MESSAGE.fromBase64Url()
        for (at in listOf(0, 20, 30, message.lastIndex)) {
            assertFails { openWebPush(message.copyOf().also { it[at] = (it[at] + 1).toByte() }, PushExample.key, PushExample.auth) }
        }
        assertFails { openWebPush(message, PushExample.key, ByteArray(16)) }
        assertFails { openWebPush(message, MemoryKeys().loadOrCreate(), PushExample.auth) }
        for (size in listOf(0, 20, 86, 100)) assertFails { openWebPush(message.copyOf(size), PushExample.key, PushExample.auth) }
    }

    @Test
    fun anAlertSaysWhatHappenedAndWhere() {
        val notice = readNotice("""{"web_push":8030,"notification":{"title":"Question","body":"Which\tcolour?","navigate":"/tasks/t2"}}""")!!
        assertEquals(listOf("Question", "Which colour?", "/tasks/t2", null), listOf(notice.title, notice.body, notice.path, notice.tag))
        assertEquals(200, readNotice("""{"notification":{"title":"${"a".repeat(500)}"}}""")!!.title.length)
        assertSame(unreadableNotice, readNotice("no json"))
        assertEquals("Something needs your attention.", readNotice("{}")!!.body)
    }

    @Test
    fun theLiveStatusIsReplacedAndClosed() {
        val company = "018f3a2b-aaaa-7bbb-8ccc-1234567890ab"
        val live = readNotice("""{"live":true,"tag":"live:$company","notification":{"title":"Two agents are at work","body":"Ada\nBo","navigate":"/"}}""")!!
        assertEquals(listOf("Ada\nBo", "live:$company", company), listOf(live.body, live.tag, live.company))
        assertTrue(readNotice("""{"live":true,"tag":"live:$company","close":true}""")!!.close)
        assertNull(readNotice("""{"live":true,"tag":"other"}"""))
    }

    @Test
    fun onlyPlacesInTheAppAreOpened() {
        assertEquals("/agents/a1", safePath("/agents/a1?file=soul.md"))
        for (bad in listOf(null, "", "tasks/t1", "//evil.example", "https://evil.example", "/a\\b", "/%64evice", "/a b", "/../x")) assertEquals("/", safePath(bad), "$bad")
    }
}
