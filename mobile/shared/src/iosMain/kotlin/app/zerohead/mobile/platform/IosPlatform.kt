@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.zerohead.mobile.platform

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.requirePoint
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.LocalAuthentication.LAContext
import platform.Security.SecAccessControlCreateWithFlags
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyKeyExchangeResult
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAccessControlPrivateKeyUsage
import platform.Security.kSecAttrAccessControl
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrApplicationTag
import platform.Security.kSecAttrIsPermanent
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecAttrService
import platform.Security.kSecAttrTokenID
import platform.Security.kSecAttrTokenIDSecureEnclave
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecClassKey
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard
import platform.Security.kSecPrivateKeyAttrs
import platform.Security.kSecReturnData
import platform.Security.kSecReturnRef
import platform.Security.kSecUseAuthenticationContext
import platform.Security.kSecValueData
import platform.UIKit.UIDevice
import platform.posix.memcpy

class IosPlatform : Platform {
    private val info = NSBundle.mainBundle
    override val serviceUrl =
        info.objectForInfoDictionaryKey("ZeroheadConnectURL") as? String ?: "https://connect.zerohead.app"
    override val appVersion = info.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

    // Since iOS 16 this is the model, such as "iPhone", and not the name the owner gave it.
    override val deviceName = UIDevice.currentDevice.name.take(100)
    override val system = "ios"
    override val deviceKeys: DeviceKeyStore = IosDeviceKeys("app.zerohead.device")
    override val accountKeys: DeviceKeyStore = IosDeviceKeys("app.zerohead.account.agree")
    override val signingKeys: SigningKeyStore = IosSigningKeys("app.zerohead.account.sign")
    override val spareKeys = AccountKeys(IosDeviceKeys("app.zerohead.account.agree.2"), IosSigningKeys("app.zerohead.account.sign.2"))
    override val browser: BrowserSignIn = IosBrowserSignIn()
    override val secrets: SecretStore = IosSecrets()
    override val settings: SettingsStore = IosSettings()

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit) = HttpClient(Darwin) { configure() }
}

/**
 * A dictionary for the Keychain, made in Core Foundation itself. A Kotlin map handed over instead
 * turns `kCFBooleanTrue` into a number on the way. Whoever calls this releases it.
 */
internal fun dictionary(vararg entries: Pair<CFTypeRef?, Any?>): CFDictionaryRef {
    val made = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    for ((key, value) in entries) {
        if (value is CPointer<*>) {
            CFDictionarySetValue(made, key, value)
        } else {
            val held = CFBridgingRetain(value)
            CFDictionarySetValue(made, key, held)
            CFRelease(held)
        }
    }
    return checkNotNull(made)
}

internal inline fun <T> query(vararg entries: Pair<CFTypeRef?, Any?>, use: (CFDictionaryRef) -> T): T {
    val made = dictionary(*entries)
    try {
        return use(made)
    } finally {
        CFRelease(made)
    }
}

internal fun ByteArray.toData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toBytes(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

/** The private key with this name, or null when there is none. [allowed] is where the person said yes. */
internal fun findKey(tag: NSData, allowed: LAContext? = null): SecKeyRef? = memScoped {
    val found = alloc<CFTypeRefVar>()
    val asked = arrayOf<Pair<CFTypeRef?, Any?>>(
        kSecClass to kSecClassKey,
        kSecAttrApplicationTag to tag,
        kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
        kSecReturnRef to kCFBooleanTrue,
    )
    val status = query(*(if (allowed == null) asked else asked + (kSecUseAuthenticationContext to allowed))) { SecItemCopyMatching(it, found.ptr) }
    when (status) {
        errSecSuccess -> {
            @Suppress("UNCHECKED_CAST")
            found.value as SecKeyRef?
        }
        errSecItemNotFound -> null
        // A locked phone, for example. Making another key here would make this another device.
        else -> error("The Keychain answered $status.")
    }
}

/** The device key, made in the Secure Enclave. Only a simulator without one keeps it in the Keychain. */
private class IosDeviceKeys(name: String) : DeviceKeyStore {
    private val lock = Mutex()
    private val tag = name.encodeToByteArray().toData()
    private var loaded: AgreementKey? = null

    override suspend fun loadOrCreate(): AgreementKey = lock.withLock {
        loaded ?: IosKey(findKey(tag) ?: create(enclave = true) ?: create(enclave = false) ?: error("The device key could not be made."))
            .also { loaded = it }
    }

    override suspend fun delete() = lock.withLock {
        loaded = null
        query(kSecClass to kSecClassKey, kSecAttrApplicationTag to tag) { SecItemDelete(it) }
        Unit
    }

    private fun create(enclave: Boolean): SecKeyRef? = memScoped {
        val access = SecAccessControlCreateWithFlags(
            null,
            kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            if (enclave) kSecAccessControlPrivateKeyUsage else 0u,
            null,
        ) ?: return null
        val private = dictionary(
            kSecAttrIsPermanent to kCFBooleanTrue,
            kSecAttrApplicationTag to tag,
            kSecAttrAccessControl to access,
        )
        val base = arrayOf<Pair<CFTypeRef?, Any?>>(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits to NSNumber(int = 256),
            kSecPrivateKeyAttrs to private,
        )
        val all = if (enclave) base + (kSecAttrTokenID to kSecAttrTokenIDSecureEnclave) else base
        try {
            query(*all) { SecKeyCreateRandomKey(it, null) }
        } finally {
            CFRelease(private)
            CFRelease(access)
        }
    }
}

internal fun publicHalf(private: SecKeyRef): ByteArray {
    val public = checkNotNull(SecKeyCopyPublicKey(private))
    val data = CFBridgingRelease(SecKeyCopyExternalRepresentation(public, null)) as NSData
    CFRelease(public)
    return data.toBytes().also(::requirePoint)
}

private class IosKey(private val private: SecKeyRef) : AgreementKey {
    override val publicKey: ByteArray = publicHalf(private)

    override suspend fun agree(peer: ByteArray): ByteArray {
        requirePoint(peer)
        val data = CFBridgingRetain(peer.toData())
        val other = query(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeyClass to kSecAttrKeyClassPublic,
        ) {
            @Suppress("UNCHECKED_CAST")
            SecKeyCreateWithData(data as platform.CoreFoundation.CFDataRef, it, null)
        }
        CFRelease(data)
        requireNotNull(other) { "not a point on P-256" }
        try {
            val secret = memScoped {
                val error = alloc<CFErrorRefVar>()
                query { SecKeyCopyKeyExchangeResult(private, kSecKeyAlgorithmECDHKeyExchangeStandard, other, it, error.ptr) }
            }
            return (CFBridgingRelease(checkNotNull(secret) { "The key agreement failed." }) as NSData).toBytes()
        } finally {
            CFRelease(other)
        }
    }
}

/** Values in the Keychain, readable after the first unlock and never moved to another phone. */
private class IosSecrets : SecretStore {
    private val service = "app.zerohead.mobile"

    override suspend fun get(name: String): String? = memScoped {
        val found = alloc<CFTypeRefVar>()
        val status = query(
            kSecClass to kSecClassGenericPassword,
            kSecAttrService to service,
            kSecAttrAccount to name,
            kSecReturnData to kCFBooleanTrue,
        ) { SecItemCopyMatching(it, found.ptr) }
        when (status) {
            errSecSuccess -> (CFBridgingRelease(found.value) as NSData).toBytes().decodeToString()
            errSecItemNotFound -> null
            else -> error("The Keychain answered $status.")
        }
    }

    override suspend fun set(name: String, value: String?) {
        if (value == null) return remove(kSecAttrAccount to name)
        // Changed in its place, so that the value before is never gone without the new one being there.
        val data = value.encodeToByteArray().toData()
        val changed = query(kSecClass to kSecClassGenericPassword, kSecAttrService to service, kSecAttrAccount to name) { which ->
            query(kSecValueData to data) { SecItemUpdate(which, it) }
        }
        if (changed == errSecSuccess) return
        check(changed == errSecItemNotFound) { "The Keychain answered $changed." }
        val status = query(
            kSecClass to kSecClassGenericPassword,
            kSecAttrService to service,
            kSecAttrAccount to name,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData to data,
        ) { SecItemAdd(it, null) }
        check(status == errSecSuccess) { "The Keychain answered $status." }
    }

    override suspend fun clear() = remove()

    private fun remove(vararg more: Pair<CFTypeRef?, Any?>) {
        val status = query(
            kSecClass to kSecClassGenericPassword,
            kSecAttrService to service,
            *more,
        ) { SecItemDelete(it) }
        check(status == errSecSuccess || status == errSecItemNotFound) { "The Keychain answered $status." }
    }
}

private class IosSettings : SettingsStore {
    private val defaults = NSUserDefaults.standardUserDefaults

    override fun get(name: String): String? = defaults.stringForKey(name)

    override fun set(name: String, value: String?) = if (value == null) defaults.removeObjectForKey(name) else defaults.setObject(value, name)
}
