//! The access file (`<data dir>/access.json`, `plan/61-build-plan.md` §2): how a program of this user
//! on this computer finds the running server and signs in to it.
//!
//! The file stays behind when a server is killed, and then anything can take its port. So nothing
//! is sent before whoever is there has shown that it wrote the file ([`Access::is_proof`]).

use std::net::SocketAddr;
use std::path::Path;

use serde::Deserialize;
use zerohead_store::{access_proof, new_token};

/// Written by the server at each start.
pub const ACCESS_FILE: &str = "access.json";

/// What the running server left for programs of this user on this computer.
#[derive(PartialEq, Deserialize)]
pub struct Access {
    url: String,
    pub(crate) token: String,
    proof_key: String,
}

impl Access {
    /// Where that server listens.
    pub fn address(&self) -> Option<SocketAddr> {
        self.url.strip_prefix("http://")?.parse().ok()
    }

    /// What is asked before anything else, new for each connection.
    pub(crate) fn new_nonce() -> String {
        new_token()
    }

    /// Whether this answer can only come from the server that wrote the file.
    pub(crate) fn is_proof(&self, nonce: &str, proof: &str) -> bool {
        let right = access_proof(&self.proof_key, &self.url, nonce);
        // Of hashes with a key that nobody else has, so the time it takes says nothing.
        access_proof(&self.proof_key, "", proof) == access_proof(&self.proof_key, "", &right)
    }
}

/// `None` when no server runs with this data directory, or one from before this file.
pub fn load_access(home: &Path) -> Option<Access> {
    serde_json::from_slice(&std::fs::read(home.join(ACCESS_FILE)).ok()?).ok()
}
