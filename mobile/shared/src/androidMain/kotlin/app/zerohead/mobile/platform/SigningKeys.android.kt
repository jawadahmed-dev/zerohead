package app.zerohead.mobile.platform

import android.app.Activity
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
import android.security.keystore.UserNotAuthenticatedException
import app.zerohead.mobile.crypto.SigningKey
import app.zerohead.mobile.crypto.rawSignature
import java.lang.ref.WeakReference
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How long the key signs after the person said yes. */
private const val SECONDS = 5

/** The app's own screen while it is in front. The phone asks over it and nowhere else. */
internal class Front {
    var activity = WeakReference<Activity>(null)
}

/**
 * The key that signs the list of devices, in the phone's own security chip where it has one. Android
 * lets it sign only for a few seconds after the fingerprint, the face or the screen lock, so that one
 * question is enough for an approval with several entries. The app asks before every signing, also when
 * the phone was unlocked a moment ago.
 */
internal class AndroidSigningKeys(private val context: Context, private val alias: String, private val front: Front) : SigningKeyStore {
    private val lock = Mutex()

    override suspend fun asks() = Confirmation.SCREEN_LOCK

    override suspend fun load(why: String): SigningKey? = lock.withLock { withContext(Dispatchers.IO) { find(why) } }

    override suspend fun createNew(why: String): SigningKey = lock.withLock {
        withContext(Dispatchers.IO) {
            if (store().containsAlias(alias)) throw SigningRefused.failed("There is a key on this phone already that zerohead did not make now. Try again.")
            // Without a lock on the screen there is nobody the key could ask for.
            if (!context.getSystemService(KeyguardManager::class.java).isDeviceSecure) throw SigningRefused.noLock()
            val chip = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
            try {
                make(strongBox = chip)
            } catch (error: ProviderException) {
                // Some phones name a chip that then cannot do it, or is full. The phone's other key store can.
                if (!chip) throw error
                make(strongBox = false)
            }
            checkNotNull(find(why))
        }
    }

    private fun find(why: String): SigningKey? = store().run {
        val private = getKey(alias, null) as? PrivateKey ?: return null
        AskedKey({ front.activity.get() }, why, private, getCertificate(alias).publicKey as ECPublicKey)
    }

    override suspend fun delete() = lock.withLock {
        withContext(Dispatchers.IO) { store().deleteEntry(alias) }
    }

    private fun make(strongBox: Boolean) {
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).run {
            initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    // The screen lock is enough for it anyway, so another finger must not end a trusted phone.
                    .setInvalidatedByBiometricEnrollment(false)
                    .setIsStrongBoxBacked(strongBox)
                    .build(),
            )
            generateKeyPair()
        }
    }
}

private class AskedKey(private val front: () -> Activity?, private val why: String, private val private: PrivateKey, public: ECPublicKey) : SigningKey {
    override val publicKey: ByteArray = byteArrayOf(0x04) + public.w.affineX.toFixed32() + public.w.affineY.toFixed32()

    override suspend fun sign(message: ByteArray): ByteArray = signAll(listOf(message)).single()

    override suspend fun signAll(messages: List<ByteArray>): List<ByteArray> {
        withContext(Dispatchers.Main) { ask() }
        return withContext(Dispatchers.IO) {
            try {
                messages.map { message ->
                    rawSignature(Signature.getInstance("SHA256withECDSA").run {
                        initSign(private)
                        update(message)
                        sign()
                    })
                }
            } catch (_: KeyPermanentlyInvalidatedException) {
                throw SigningRefused.gone()
            } catch (_: UserNotAuthenticatedException) {
                throw SigningRefused.failed("The phone took too long. Try again.")
            }
        }
    }

    private suspend fun ask() {
        val activity = front() ?: throw SigningRefused.failed("Open zerohead on this phone, then try again.")
        ask(activity)
    }

    private suspend fun ask(context: Activity): Unit = suspendCancellableCoroutine { waiting ->
        val cancel = CancellationSignal()
        waiting.invokeOnCancellation { cancel.cancel() }
        BiometricPrompt.Builder(context)
            .setTitle(why)
            .setDescription("zerohead asks for this before it changes who can open your computers.")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
            .authenticate(
                cancel, context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (waiting.isActive) waiting.resume(Unit)
                    }

                    // A finger that was not known is no end: the phone goes on asking.
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (!waiting.isActive) return
                        waiting.resumeWithException(
                            when (errorCode) {
                                BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> SigningRefused.saidNo()
                                BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> SigningRefused.noLock()
                                else -> SigningRefused.failed("The phone could not check that it is you: $errString")
                            },
                        )
                    }
                },
            )
    }
}
