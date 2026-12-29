//! A P-256 key that is encrypted in a file, and in memory only while it signs.

use aes_gcm::aead::{Aead as _, Payload};
use aes_gcm::{Aes256Gcm, KeyInit as _};
use p256::ecdsa::SigningKey;
use p256::ecdsa::signature::Signer as _;
use rand_core::{OsRng, RngCore as _};
use zeroize::{Zeroize as _, Zeroizing};

use crate::file::{Bytes, Key};
use crate::protocol::Signature;

/// The key that encrypts a P-256 key.
pub(crate) type SealingKey = Zeroizing<[u8; 32]>;

pub(crate) fn random<const N: usize>() -> [u8; N] {
    let mut bytes = [0; N];
    OsRng.fill_bytes(&mut bytes);
    bytes
}

pub(crate) fn new_key() -> SigningKey {
    SigningKey::random(&mut OsRng)
}

pub(crate) fn public_key(key: &SigningKey) -> Key {
    let point = key.verifying_key().to_encoded_point(false);
    point
        .as_bytes()
        .try_into()
        .expect("an uncompressed point has 65 bytes")
}

/// The nonce and the encrypted key. `bound` is from [`crate::file::Protection::bound_to`].
pub(crate) fn seal(with: &SealingKey, key: &SigningKey, bound: &[u8]) -> (Bytes, Bytes) {
    let nonce = random::<12>();
    let mut scalar = key.to_bytes();
    let sealed = Aes256Gcm::new(with.as_slice().into())
        .encrypt(
            &nonce.into(),
            Payload {
                msg: &scalar,
                aad: bound,
            },
        )
        .expect("32 bytes are not too long for AES-GCM");
    scalar.as_mut_slice().zeroize();
    (Bytes(nonce.to_vec()), Bytes(sealed))
}

/// None when `with` is not the key it was sealed with, or anything of it was changed.
pub(crate) fn open(
    with: &SealingKey,
    nonce: &Bytes,
    sealed: &Bytes,
    bound: &[u8],
    public: &Key,
) -> Option<SigningKey> {
    let nonce: [u8; 12] = nonce.0.as_slice().try_into().ok()?;
    let scalar = Zeroizing::new(
        Aes256Gcm::new(with.as_slice().into())
            .decrypt(
                &nonce.into(),
                Payload {
                    msg: &sealed.0,
                    aad: bound,
                },
            )
            .ok()?,
    );
    // It wipes itself when it is dropped.
    let key = SigningKey::from_slice(&scalar).ok()?;
    (public_key(&key) == *public).then_some(key)
}

/// ES256: SHA-256 and `r || s`.
pub(crate) fn sign(key: &SigningKey, messages: &[Bytes]) -> Vec<Signature> {
    messages
        .iter()
        .map(|message| {
            let signature: p256::ecdsa::Signature = key.sign(&message.0);
            signature.to_bytes().into()
        })
        .collect()
}

/// Whether `signatures` are what `key` makes of `messages`. For signatures of a chip.
pub(crate) fn verify(key: &Key, messages: &[Bytes], signatures: &[Signature]) -> bool {
    use p256::ecdsa::signature::Verifier as _;
    let Ok(key) = p256::ecdsa::VerifyingKey::from_sec1_bytes(key) else {
        return false;
    };
    messages.len() == signatures.len()
        && messages.iter().zip(signatures).all(|(message, signature)| {
            p256::ecdsa::Signature::from_slice(signature)
                .is_ok_and(|signature| key.verify(&message.0, &signature).is_ok())
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_sealed_key_opens_only_with_all_its_parts() {
        let with = Zeroizing::new([7; 32]);
        let key = new_key();
        let public = public_key(&key);
        let (nonce, sealed) = seal(&with, &key, b"bound");
        assert_eq!(sealed.0.len(), 48);
        assert!(open(&with, &nonce, &sealed, b"bound", &public) == Some(key));

        let other = public_key(&new_key());
        let mut changed = sealed.clone();
        changed.0[0] ^= 1;
        assert!(open(&Zeroizing::new([8; 32]), &nonce, &sealed, b"bound", &public).is_none());
        assert!(open(&with, &nonce, &sealed, b"other", &public).is_none());
        assert!(open(&with, &nonce, &changed, b"bound", &public).is_none());
        assert!(open(&with, &Bytes(vec![0; 12]), &sealed, b"bound", &public).is_none());
        assert!(open(&with, &Bytes(vec![0; 11]), &sealed, b"bound", &public).is_none());
        assert!(open(&with, &nonce, &sealed, b"bound", &other).is_none());
    }
}
