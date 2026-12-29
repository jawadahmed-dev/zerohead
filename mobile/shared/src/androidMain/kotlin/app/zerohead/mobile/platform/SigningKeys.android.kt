package app.zerohead.mobile.platform

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.rawSignature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val ALIAS = "zerohead.account.sign"

/**
 * The key that signs the list of devices, in the phone's own security chip where it has one. Android
 * lets it sign only right after the fingerprint, the face or the screen lock, once for each signature.
 */
internal class AndroidSigningKeys(private val context: Context) : SigningKeyStore {
    private val lock = Mutex()

    override suspend fun loadOrCreate(why: String): SigningKey = lock.withLock {
        withContext(Dispatchers.IO) {
            val store = store()
            if (!store.containsAlias(ALIAS)) {
                // Without a lock on the screen there is nobody the key could ask for.
                if (!context.getSystemService(KeyguardManager::class.java).isDeviceSecure) throw SigningRefused.noLock()
                try {
                    make(strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE))
                } catch (_: StrongBoxUnavailableException) {
                    make(strongBox = false)
                }
            }
            AskedKey(context, why, store.getKey(ALIAS, null) as PrivateKey, store.getCertificate(ALIAS).publicKey as ECPublicKey)
        }
    }

    override suspend fun delete() = lock.withLock {
        withContext(Dispatchers.IO) { store().deleteEntry(ALIAS) }
    }

    private fun make(strongBox: Boolean) {
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).run {
            initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .setIsStrongBoxBacked(strongBox)
                    .build(),
            )
            generateKeyPair()
        }
    }
}

private class AskedKey(private val context: Context, private val why: String, private val private: PrivateKey, public: ECPublicKey) : SigningKey {
    override val publicKey: ByteArray = byteArrayOf(0x04) + public.w.affineX.toFixed32() + public.w.affineY.toFixed32()

    override suspend fun sign(message: ByteArray): ByteArray {
        val signature = withContext(Dispatchers.IO) {
            try {
                Signature.getInstance("SHA256withECDSA").apply { initSign(private) }
            } catch (_: KeyPermanentlyInvalidatedException) {
                throw SigningRefused.gone()
            }
        }
        val allowed = withContext(Dispatchers.Main) { ask(signature) }
        return withContext(Dispatchers.IO) {
            allowed.update(message)
            rawSignature(allowed.sign())
        }
    }

    private suspend fun ask(signature: Signature): Signature = suspendCancellableCoroutine { waiting ->
        val cancel = CancellationSignal()
        waiting.invokeOnCancellation { cancel.cancel() }
        BiometricPrompt.Builder(context)
            .setTitle(why)
            .setDescription("zerohead asks for this before it changes who can open your computers.")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
            .authenticate(
                BiometricPrompt.CryptoObject(signature), cancel, context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (waiting.isActive) waiting.resume(result.cryptoObject?.signature ?: signature)
                    }

                    // A finger that was not known is no end: the phone goes on asking.
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (!waiting.isActive) return
                        waiting.resumeWithException(
                            when (errorCode) {
                                BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> SigningRefused.cancelled()
                                BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> SigningRefused.noLock()
                                else -> SigningRefused("The phone could not check that it is you: $errString")
                            },
                        )
                    }
                },
            )
    }
}
