package app.zerohead.mobile.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH

private val ecdh get() = CryptographyProvider.Default.get(ECDH)

/** The private half of a new key, 32 bytes, for [agreementKey]. Only a computer has to keep one itself. */
internal suspend fun Crypto.newAgreementSecret(): ByteArray =
    ecdh.keyPairGenerator(EC.Curve.P256).generateKey().privateKey.encodeToByteArray(EC.PrivateKey.Format.RAW)

internal suspend fun Crypto.agreementKey(secret: ByteArray): AgreementKey {
    val public = P256.publicKey(secret)
    val key = ecdh.privateKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PrivateKey.Format.RAW, secret)
    return object : AgreementKey {
        override val publicKey = public

        override suspend fun agree(peer: ByteArray): ByteArray {
            requirePoint(peer)
            return key.sharedSecretGenerator().generateSharedSecretToByteArray(ecdh.publicKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PublicKey.Format.RAW, peer))
        }
    }
}
