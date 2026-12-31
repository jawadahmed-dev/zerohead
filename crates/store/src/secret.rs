//! Tokens and access proofs.

use sha2::{Digest, Sha256};

fn random_bytes<const N: usize>() -> [u8; N] {
    let mut bytes = [0; N];
    getrandom::fill(&mut bytes).expect("the operating system has no random numbers");
    bytes
}

/// A new secret token: 256 random bits as hex.
pub fn new_token() -> String {
    hex(&random_bytes::<32>())
}

/// The hash stored for a token.
pub(crate) fn hash_token(token: &str) -> String {
    hex(&Sha256::digest(token.as_bytes()))
}

/// RFC 2104.
pub fn hmac_sha256(key: &[u8], message: &[u8]) -> [u8; 32] {
    let mut block = [0u8; 64];
    if key.len() > block.len() {
        block[..32].copy_from_slice(&Sha256::digest(key));
    } else {
        block[..key.len()].copy_from_slice(key);
    }
    let inner = Sha256::new()
        .chain_update(block.map(|byte| byte ^ 0x36))
        .chain_update(message)
        .finalize();
    Sha256::new()
        .chain_update(block.map(|byte| byte ^ 0x5c))
        .chain_update(inner)
        .finalize()
        .into()
}

/// What shows that a server wrote the access file that has this key and address
/// (`auth.challenge`). The address is in it, so that nobody at another one can pass the question
/// on to the real server and use its answer.
pub fn access_proof(proof_key: &str, url: &str, nonce: &str) -> String {
    let message = format!("zerohead-access-v1\n{url}\n{nonce}");
    hex(&hmac_sha256(proof_key.as_bytes(), message.as_bytes()))
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_proof_of_the_access_file_is_the_one_in_the_build_plan() {
        // RFC 4231, test case 2, and one with a key longer than a block (case 6).
        let mac = hmac_sha256(b"Jefe", b"what do ya want for nothing?");
        assert!(hex(&mac).starts_with("5bdcc146bf60754e6a042426089575c7"));
        let long = hmac_sha256(
            &[0xaa; 131],
            b"Test Using Larger Than Block-Size Key - Hash Key First",
        );
        assert!(hex(&long).starts_with("60e431591ee0b67f0d8a26aacbf5b77f"));
        let proof = access_proof("key", "http://127.0.0.1:4747", "0123456789abcdef");
        assert_eq!(
            proof,
            "650d3c0b3608781d02b778e17890f9af8cbadce01eff86cf208762860692099f"
        );
    }

    #[test]
    fn tokens_are_long_and_never_repeat() {
        let (first, second) = (new_token(), new_token());
        assert_eq!(first.len(), 64);
        assert_ne!(first, second);
    }

    #[test]
    fn hashing_is_sha_256() {
        assert_eq!(
            hash_token("abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }
}
