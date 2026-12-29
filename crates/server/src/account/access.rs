//! The access file (`plan/61-build-plan.md` §2): how a program of this user on this computer signs
//! in. The token is new at each start and otherwise only in memory. Whoever has it is the owner at
//! his computer, so no other session may change the account.

use std::path::Path;

use sha2::{Digest, Sha256};
use zerohead_core::Device;
use zerohead_store::Store;
use zeroize::Zeroizing;

use crate::connect_link::write_private;

pub const FILE: &str = "access.json";

pub(crate) struct AccessToken(Zeroizing<String>);

impl AccessToken {
    pub(crate) fn new() -> Self {
        let mut random = Zeroizing::new([0u8; 32]);
        // As for every other token: without randomness there is no server.
        getrandom::fill(&mut *random).expect("the system has no randomness");
        Self(Zeroizing::new(format!(
            "zha_{}",
            zerohead_link::account::base64url(&*random)
        )))
    }

    /// Compares hashes, so that the time it takes says nothing about the token.
    fn is(&self, token: &str) -> bool {
        Sha256::digest(token) == Sha256::digest(self.0.as_str())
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
        Ok(store.device_for_token(token)?.map(|device| (device, false)))
    }

    pub(crate) fn write(&self, home: &Path, url: &str, server_id: &str) -> std::io::Result<()> {
        write_private(
            home,
            FILE,
            &serde_json::json!({
                "version": 1,
                "url": url,
                "token": self.0.as_str(),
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
