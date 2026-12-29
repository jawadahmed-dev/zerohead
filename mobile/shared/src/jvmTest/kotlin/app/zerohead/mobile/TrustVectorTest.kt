package app.zerohead.mobile

import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.P256
import app.zerohead.mobile.trust.ApprovalAnswer
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.Offer
import app.zerohead.mobile.trust.TrustException
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.approvalNumber
import app.zerohead.mobile.trust.commitment
import app.zerohead.mobile.trust.keyId
import app.zerohead.mobile.trust.readEntry
import app.zerohead.mobile.trust.recoveryCode
import app.zerohead.mobile.trust.recoveryKey
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules of `crates/trust`, held to the same cases (`connect/protocol/vectors/trust-list.json`). */
@OptIn(ExperimentalStdlibApi::class)
class TrustVectorTest {
    private val vectors = Json.parseToJsonElement(repo.resolve("connect/protocol/vectors/trust-list.json").readText()).jsonObject
    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonObject.entries(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.content.hexToByteArray() }

    private fun of(vararg fields: Pair<String, Any?>) = JsonObject(fields.associate { (name, value) -> name to json(value) })
    private fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map(::json))
        else -> JsonPrimitive(value.toString())
    }

    private fun summary(list: TrustList) = of(
        "id" to list.id,
        "head" to list.head,
        "count" to list.size,
        "account_id" to list.accountId,
        "service" to list.service,
        "recovery_key" to list.recoveryKey,
        "trusted" to list.trusted,
        "closed" to list.closed,
        "devices" to list.devices.map {
            of(
                "id" to it.id, "agree_key" to it.record.agreeKey, "name" to it.record.name, "platform" to it.record.platform,
                "may_approve" to it.mayApprove, "added_at" to it.addedAt, "added_by" to it.addedBy,
            )
        },
        "hosts" to list.hosts.map {
            of(
                "server_id" to it.record.serverId, "host_key" to it.record.hostKey, "computer_id" to it.record.computerId,
                "epoch" to it.record.epoch, "name" to it.record.name, "platform" to it.record.platform,
                "app" to it.record.app, "added_at" to it.addedAt,
            )
        },
        "removed_hosts" to list.removedHosts.map { (id, stop) -> of("computer_id" to id, "stop_agents" to stop) },
    )

    @Test
    fun everyCaseEndsAsItDoesOnTheComputer() = runTest {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size > 100)
        for (case in cases) {
            val name = case.text("name")
            val held = case.entries("held")
            var list = if (held.isEmpty()) null else TrustList.verify(held)
            val before = list
            var refused: String? = null
            try {
                list = before?.follow(case.entries("given")) { next, _ -> list = next } ?: TrustList.verify(case.entries("given"))
            } catch (error: TrustException) {
                refused = error.refusal.code
            }
            assertEquals(case.getValue("refused").jsonPrimitive.contentOrNull, refused, name)
            assertEquals(case.getValue("after"), list?.let(::summary) ?: JsonNull, name)
        }
    }

    /** What this app signs is, byte for byte, what the computer would have. */
    @Test
    fun entriesAreWrittenAsTheyAreRead() = runTest {
        val key = assertNotNull(recoveryKey("0123456789ABCDEFGHJKMNPQRSTVWX", "acct_vector", "0".repeat(64)))
        val kinds = mutableSetOf<String>()
        for (case in vectors.getValue("cases").jsonArray.map { it.jsonObject }) {
            if (case.getValue("refused") !is JsonNull) continue
            for (bytes in case.entries("held") + case.entries("given")) {
                val entry = readEntry(bytes).entry
                kinds += entry.body::class.simpleName!!
                assertContentEquals(bytes.dropLast(64).toByteArray(), entry.sign(key).dropLast(64).toByteArray())
            }
        }
        assertEquals(9, kinds.size, "every kind: $kinds")
    }

    @Test
    fun theNumberIsTheSame() = runTest {
        for (case in vectors.getValue("approvals").jsonArray.map { it.jsonObject }) {
            val offer = case.text("offer").hexToByteArray()
            val random = case.text("random").hexToByteArray()
            assertContentEquals(offer, Offer.parse(offer).encode())
            assertEquals(case.text("commitment"), commitment(offer, random))
            val answer = ApprovalAnswer(case.text("approver_random"), case.text("list_id"), case.text("head"), case.text("approver"))
            assertEquals(case.text("number"), approvalNumber(offer, random, answer))
        }
    }

    @Test
    fun aRecoveryCodeMakesTheSameKey() = runTest {
        val recovery = vectors.getValue("recovery").jsonObject
        for (case in recovery.getValue("keys").jsonArray.map { it.jsonObject }) {
            assertEquals(case.text("public_key"), recoveryKey(case.text("typed"), case.text("account_id"), case.text("first_device"))?.publicKey?.toHex())
        }
        for (typed in recovery.getValue("refused").jsonArray) assertNull(recoveryKey(typed.jsonPrimitive.content, "acct_vector", "0".repeat(64)))
        assertEquals("01234-56789-ABCDE-FGHJK-MNPQR-STVWX", recoveryCode(ByteArray(30) { (it + 32).toByte() }))
    }

    /** From nothing to a recovered list, all of it signed here. */
    @Test
    fun aListMadeHereIsAList() = runTest {
        val first = Crypto.signingKey(ByteArray(32) { 1 })
        val second = Crypto.signingKey(ByteArray(32) { 2 })
        val code = assertNotNull(recoveryKey("0".repeat(30), "acct_1", "0".repeat(64)))
        val next = assertNotNull(recoveryKey("1".repeat(30), "acct_1", "0".repeat(64)))
        fun device(key: ByteArray, agree: Byte) =
            DeviceRecord(key.toHex(), P256.publicKey(ByteArray(32) { agree }).toHex(), "Phone", "android")

        val start = Body.Start("acct_1", "https://connect.example", device(first.publicKey, 11), code.publicKey.toHex())
        var list = TrustList.start(TrustList.first(1, start).sign(first))
        val id = keyId(first.publicKey)
        val host = HostRecord("srv", P256.publicKey(ByteArray(32) { 9 }).toHex(), "comp", list.nextEpoch("srv"), "PC", "linux", id)
        list = list.add(list.next(id, 2, Body.Host(host)).sign(first))
        assertEquals(2, list.nextEpoch("srv"))
        val recover = Body.Recover(device(second.publicKey, 12), listOf(id), next.publicKey.toHex())
        list = list.add(list.next(keyId(code.publicKey), 3, recover).sign(code))
        assertEquals(listOf(keyId(second.publicKey)), list.devices.map { it.id })
        assertEquals("comp", list.hostOfServer("srv")?.record?.computerId)
    }

    @Test
    fun theCurveIsTheSystemsOwn() {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        repeat(20) {
            val pair = keys.generateKeyPair()
            fun bytes(value: java.math.BigInteger) = value.toByteArray().takeLast(32).toByteArray().let { ByteArray(32 - it.size) + it }
            val point = (pair.public as ECPublicKey).w
            val public = byteArrayOf(4) + bytes(point.affineX) + bytes(point.affineY)
            assertContentEquals(public, P256.publicKey(bytes((pair.private as ECPrivateKey).s)))
            assertTrue(P256.isOnCurve(public))
            public[64] = (public[64].toInt() xor 1).toByte()
            assertFalse(P256.isOnCurve(public))
        }
        assertFalse(P256.isPrivateKey(ByteArray(32)))
        val order = "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551".hexToByteArray()
        assertFalse(P256.isPrivateKey(order))
        order[31] = 0x50
        assertTrue(P256.isPrivateKey(order))
        // The largest key is minus one, so its point is the generator's with the other sign.
        assertContentEquals(P256.publicKey(ByteArray(32).also { it[31] = 1 }).copyOf(33), P256.publicKey(order).copyOf(33))
    }
}
