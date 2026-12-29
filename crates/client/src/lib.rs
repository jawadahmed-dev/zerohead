//! How a program on the same computer signs in to the local zerohead server and calls it over
//! `/ws`: the access file that the running server leaves for programs of this user, and the request and
//! event client. The command line and the terminal UI use it.

use std::net::SocketAddr;

use thiserror::Error;
use zerohead_core::RpcError;

pub mod auth;
mod client;

pub use client::{RpcClient, ServerMessage, SocketFlags};

#[derive(Debug, Error)]
pub enum ClientError {
    #[error(
        "cannot reach the zerohead server at http://{addr}. Make sure `zerohead serve` is running."
    )]
    ServerUnreachable { addr: SocketAddr },
    #[error("zerohead does not run here, or it is older than this program. Start it again.")]
    NotRunning,
    #[error("zerohead runs at http://{runs} with this data, and not at http://{addr}")]
    RunsElsewhere { runs: SocketAddr, addr: SocketAddr },
    /// Nothing was sent to it.
    #[error(
        "something else than your zerohead answers at http://{addr}, so nothing was sent to it. Restart zerohead."
    )]
    NotOurs { addr: SocketAddr },
    #[error("RPC error ({method}): {error}")]
    Rpc { method: String, error: RpcError },
    #[error("connection closed")]
    ConnectionClosed,
    /// The server closed the socket with this code and reason (a remembered computer that could
    /// not be reached, `plan/08` §4.3).
    #[error("connection closed ({code} {reason})")]
    Closed { code: u16, reason: String },
    #[error("protocol error: {0}")]
    Protocol(String),
    #[error("store error: {0}")]
    Store(#[from] zerohead_store::StoreError),
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),
}
