//! The access file (`plan/61-build-plan.md` §2): how a program of this user on this computer signs
//! in. The token is new at each start and otherwise only in memory. Whoever has it is the owner at
//! his computer, so no other session may change the account.

use std::path::Path;
use std::sync::OnceLock;

use sha2::{Digest, Sha256};
use zerohead_core::Device;
use zerohead_store::{Store, access_proof};
use zeroize::Zeroizing;

use crate::connect_link::write_private;

pub const FILE: &str = "access.json";

pub(crate) struct AccessToken {
    token: Zeroizing<String>,
    /// Only shows that this server wrote the file ([`AccessToken::prove`]). It signs nobody in.
    proof_key: Zeroizing<String>,
    /// As the file has it.
    url: OnceLock<String>,
    #[cfg(feature = "test-devices")]
    fixtures: std::sync::Mutex<std::collections::HashSet<[u8; 32]>>,
}

impl AccessToken {
    pub(crate) fn new() -> Self {
        let mut random = Zeroizing::new([0u8; 32]);
        // As for every other token: without randomness there is no server.
        getrandom::fill(&mut *random).expect("the system has no randomness");
        Self {
            token: Zeroizing::new(format!(
                "zha_{}",
                zerohead_link::account::base64url(&*random)
            )),
            proof_key: Zeroizing::new(zerohead_store::new_token()),
            url: OnceLock::new(),
            #[cfg(feature = "test-devices")]
            fixtures: Default::default(),
        }
    }

    /// The answer to a program that asks before it sends the token. `None` when it did not send
    /// random bytes, or before there is a file.
    pub(crate) fn prove(&self, nonce: &str) -> Option<String> {
        let random =
            (16..=128).contains(&nonce.len()) && nonce.bytes().all(|b| b.is_ascii_graphic());
        let url = self.url.get().filter(|_| random)?;
        Some(access_proof(&self.proof_key, url, nonce))
    }

    /// Compares hashes, so that the time it takes says nothing about the token.
    fn is(&self, token: &str) -> bool {
        Sha256::digest(token) == Sha256::digest(self.token.as_str())
    }

    #[cfg(feature = "test-devices")]
    pub(crate) fn fixture(&self, store: &Store, name: &str) -> zerohead_store::Result<String> {
        let (_, token) = store.add_device(name)?;
        self.fixtures
            .lock()
            .unwrap()
            .insert(Sha256::digest(&token).into());
        Ok(token)
    }

    /// The device behind a token, and whether it is this computer's own access file.
    pub(crate) fn sign_in(
        &self,
        store: &Store,
        token: &str,
    ) -> zerohead_store::Result<Option<(Device, bool)>> {
        if self.is(token) {
            return Ok(Some((store.local_access_device()?, true)));
        }
        #[cfg(feature = "test-devices")]
        if self
            .fixtures
            .lock()
            .unwrap()
            .contains(&<[u8; 32]>::from(Sha256::digest(token)))
            && let Some(device) = store.device_for_token(token)?
        {
            return Ok(Some((device, false)));
        }
        Ok(None)
    }

    pub(crate) fn write(&self, home: &Path, url: &str, server_id: &str) -> std::io::Result<()> {
        // Before the file is there, so that whoever reads it gets an answer.
        let _ = self.url.set(url.to_owned());
        write_private(
            home,
            FILE,
            &serde_json::json!({
                "version": 1,
                "url": url,
                "token": self.token.as_str(),
                "proof_key": self.proof_key.as_str(),
                "server_id": server_id,
                "pid": std::process::id(),
            }),
        )
    }
}

pub(crate) fn remove(home: &Path) {
    if let Err(error) = std::fs::remove_file(home.join(FILE))
        && error.kind() != std::io::ErrorKind::NotFound
    {
        tracing::warn!(%error, "could not remove the access file");
    }
}
