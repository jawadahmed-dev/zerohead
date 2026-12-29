//! The recovery code and the key it makes (`PROTOCOL.md` §17.4). The key is made on the device
//! each time, and only its public half is in the list.

use crate::entry::{KeyId, PublicKey, key_id};
use hkdf::Hkdf;
use p256::ecdsa::SigningKey;
use rand::{RngCore, rngs::OsRng};
use sha2::Sha256;
use zeroize::Zeroizing;

/// 32 characters without I, L, O and U, which are easily misread.
const LETTERS: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const LENGTH: usize = 30;
const SALT: &[u8] = b"zerohead-recovery-v1";

/// 150 random bits as `XXXXX-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX`.
pub fn new_recovery_code() -> Zeroizing<String> {
    let mut random = Zeroizing::new([0u8; LENGTH]);
    OsRng.fill_bytes(&mut *random);
    let mut code = Zeroizing::new(String::with_capacity(LENGTH + 5));
    for (at, byte) in random.iter().enumerate() {
        if at > 0 && at % 5 == 0 {
            code.push('-');
        }
        code.push(LETTERS[usize::from(byte & 31)].into());
    }
    code
}

/// What was typed, as the code was written: any case, any white space and dashes, and the letters that
/// people read for a digit.
fn normal(typed: &str) -> Option<Zeroizing<String>> {
    let mut code = Zeroizing::new(String::with_capacity(LENGTH));
    for letter in typed.chars() {
        let letter = match letter.to_ascii_uppercase() {
            '-' | '\u{2010}'..='\u{2015}' | '\u{2212}' => continue,
            letter if letter.is_whitespace() => continue,
            'O' => '0',
            'I' | 'L' => '1',
            letter => letter,
        };
        if code.len() == LENGTH || !letter.is_ascii() || !LETTERS.contains(&(letter as u8)) {
            return None;
        }
        code.push(letter);
    }
    (code.len() == LENGTH).then_some(code)
}

pub struct RecoveryKey(SigningKey);

impl RecoveryKey {
    /// None when it is no recovery code at all. The account and the device that began the list are
    /// mixed in ([`TrustList::first_device`](crate::TrustList::first_device)). The public half is
    /// for everyone to read, and whoever copies it into a list of their own has a list that this
    /// code does not fit.
    pub fn from_code(typed: &str, account_id: &str, first_device: &KeyId) -> Option<Self> {
        let code = normal(typed)?;
        let kdf = Hkdf::<Sha256>::new(Some(SALT), code.as_bytes());
        // The first try is a valid key in all but one of four billion cases.
        (0u8..=255).find_map(|attempt| {
            let mut secret = Zeroizing::new([0u8; 32]);
            kdf.expand_multi_info(
                &[account_id.as_bytes(), &[0], first_device, &[attempt]],
                &mut *secret,
            )
            .ok()?;
            SigningKey::from_slice(&*secret).ok().map(Self)
        })
    }

    pub fn signing_key(&self) -> &SigningKey {
        &self.0
    }

    pub fn public_key(&self) -> PublicKey {
        let mut key = [0; 65];
        key.copy_from_slice(self.0.verifying_key().to_encoded_point(false).as_bytes());
        key
    }

    pub fn id(&self) -> KeyId {
        key_id(&self.public_key())
    }
}
