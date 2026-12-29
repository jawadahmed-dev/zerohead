@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.rawSignature
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.Security.SecAccessControlCreateWithFlags
import platform.Security.SecItemDelete
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateSignature
import platform.Security.SecKeyRef
import platform.Security.kSecAccessControlPrivateKeyUsage
import platform.Security.kSecAccessControlUserPresence
import platform.Security.kSecAttrAccessControl
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly
import platform.Security.kSecAttrApplicationTag
import platform.Security.kSecAttrIsPermanent
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecAttrTokenID
import platform.Security.kSecAttrTokenIDSecureEnclave
import platform.Security.kSecClass
import platform.Security.kSecClassKey
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA256
import platform.Security.kSecPrivateKeyAttrs

/** Only the simulator has no Secure Enclave, and nothing worth keeping either. What is built for a phone has no such way. */
internal expect val simulator: Boolean

/**
 * The key that signs the list of devices, in the Secure Enclave. The iPhone asks for the face, the finger
 * or the passcode once for each signing, also when it has several messages. Without a passcode there is no
 * such key.
 */
internal class IosSigningKeys : SigningKeyStore {
    private val lock = Mutex()
    private val tag = "app.zerohead.account.sign".encodeToByteArray().toData()

    override suspend fun asks() = Confirmation.SCREEN_LOCK

    override suspend fun load(why: String): SigningKey? = lock.withLock {
        findKey(tag)?.let { key -> key.using { AskedKey(why, tag, publicHalf(it)) } }
    }

    override suspend fun createNew(why: String): SigningKey = lock.withLock {
        val planted = findKey(tag)
        if (planted != null) {
            CFRelease(planted)
            throw SigningRefused.failed("There is a key on this iPhone already that zerohead did not make now. Try again.")
        }
        create().using { AskedKey(why, tag, publicHalf(it)) }
    }

    override suspend fun delete() = lock.withLock {
        query(kSecClass to kSecClassKey, kSecAttrApplicationTag to tag) { SecItemDelete(it) }
        Unit
    }

    private fun create(): SecKeyRef {
        if (!simulator && !LAContext().canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null)) throw SigningRefused.noLock()
        val access = SecAccessControlCreateWithFlags(
            null,
            if (simulator) kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly else kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly,
            if (simulator) 0u else kSecAccessControlPrivateKeyUsage or kSecAccessControlUserPresence,
            null,
        ) ?: throw SigningRefused.noLock()
        val private = dictionary(kSecAttrIsPermanent to kCFBooleanTrue, kSecAttrApplicationTag to tag, kSecAttrAccessControl to access)
        val base = arrayOf<Pair<CFTypeRef?, Any?>>(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits to NSNumber(int = 256),
            kSecPrivateKeyAttrs to private,
        )
        try {
            return query(*(if (simulator) base else base + (kSecAttrTokenID to kSecAttrTokenIDSecureEnclave))) { SecKeyCreateRandomKey(it, null) }
                ?: error("The key of this phone could not be made.")
        } finally {
            CFRelease(private)
            CFRelease(access)
        }
    }
}

/** Whoever gets a key from the system gives it back. */
private inline fun <T> SecKeyRef.using(use: (SecKeyRef) -> T): T = try {
    use(this)
} finally {
    CFRelease(this)
}

private class AskedKey(private val why: String, private val tag: NSData, override val publicKey: ByteArray) : SigningKey {
    override suspend fun sign(message: ByteArray): ByteArray = signAll(listOf(message)).single()

    /** The answer is in the [LAContext], and the key that is found with it needs no other one. */
    override suspend fun signAll(messages: List<ByteArray>): List<ByteArray> {
        val context = LAContext()
        // Unlocking the phone a moment ago is no yes to this.
        context.touchIDAuthenticationAllowableReuseDuration = 0.0
        context.localizedReason = why
        try {
            if (!simulator) context.ask()
            return withContext(Dispatchers.IO) {
                val key = findKey(tag, context.takeIf { !simulator }) ?: throw SigningRefused.gone()
                key.using { private -> messages.map { sign(private, it) } }
            }
        } finally {
            // The yes ends with this signing.
            context.invalidate()
        }
    }

    private suspend fun LAContext.ask(): Unit = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { invalidate() }
        evaluatePolicy(LAPolicyDeviceOwnerAuthentication, why) { yes, error ->
            if (!waiting.isActive) return@evaluatePolicy
            if (yes) waiting.resume(Unit) else waiting.resumeWithException(refusal(error?.code))
        }
    }

    private fun sign(private: SecKeyRef, message: ByteArray): ByteArray = memScoped {
        val error = alloc<CFErrorRefVar>()
        val data = CFBridgingRetain(message.toData())
        @Suppress("UNCHECKED_CAST")
        val signature = SecKeyCreateSignature(private, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, data as CFDataRef, error.ptr)
        CFRelease(data)
        if (signature == null) throw refusal(error.value?.let { (CFBridgingRelease(it) as? NSError)?.code })
        rawSignature((CFBridgingRelease(signature) as NSData).toBytes())
    }

    /** LAError: -2 the person, -4 the system, -9 the app, -5 no passcode. */
    private fun refusal(code: Long?) = when (code) {
        -2L, -4L, -9L, -128L -> SigningRefused.saidNo()
        -5L -> SigningRefused.noLock()
        else -> SigningRefused.failed("The iPhone could not check that it is you. Try again.")
    }
}
