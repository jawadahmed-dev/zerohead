@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.rawSignature
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
import platform.Foundation.NSProcessInfo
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

/**
 * The key that signs the list of devices, in the Secure Enclave. The iPhone asks for the face, the finger
 * or the passcode for each signature. Without a passcode there is no such key.
 */
internal class IosSigningKeys : SigningKeyStore {
    private val lock = Mutex()
    private val tag = "app.zerohead.account.sign".encodeToByteArray().toData()

    override suspend fun loadOrCreate(why: String): SigningKey = lock.withLock {
        AskedKey(findKey(tag) ?: create())
    }

    override suspend fun delete() = lock.withLock {
        query(kSecClass to kSecClassKey, kSecAttrApplicationTag to tag) { SecItemDelete(it) }
        Unit
    }

    private fun create(): SecKeyRef {
        // Only a simulator has no Secure Enclave, and nothing worth keeping either.
        val simulator = NSProcessInfo.processInfo.environment["SIMULATOR_UDID"] != null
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

private class AskedKey(private val private: SecKeyRef) : SigningKey {
    override val publicKey: ByteArray = publicHalf(private)

    /** It waits for the person, so not on the thread that draws. */
    override suspend fun sign(message: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        memScoped {
            val error = alloc<CFErrorRefVar>()
            val data = CFBridgingRetain(message.toData())
            @Suppress("UNCHECKED_CAST")
            val signature = SecKeyCreateSignature(private, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, data as CFDataRef, error.ptr)
            CFRelease(data)
            if (signature == null) {
                // LAError: -2 the person, -4 the system, -9 the app.
                val code = error.value?.let { (CFBridgingRelease(it) as? NSError)?.code }
                throw when (code) {
                    -2L, -4L, -9L, -128L -> SigningRefused.cancelled()
                    -5L -> SigningRefused.noLock()
                    else -> SigningRefused("The iPhone could not check that it is you. Try again.")
                }
            }
            rawSignature((CFBridgingRelease(signature) as NSData).toBytes())
        }
    }
}
