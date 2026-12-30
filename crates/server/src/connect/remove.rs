//! Refusing a device here and removing its old registration at Connect.
use std::time::Duration;

use crate::AppState;
use crate::rpc::Outcome;
use zerohead_core::RpcError;
use zerohead_core::rpc::{ConnectDeviceParams, ConnectStatusResult};
use zerohead_link::remove_paired_device;

/// No call made for the owner waits on the service longer than this.
const CALL_LIMIT: Duration = Duration::from_secs(20);
async fn status(state: &AppState) -> Outcome<ConnectStatusResult> {
    let state = state.clone();
    tokio::task::spawn_blocking(move || super::status(&state))
        .await
        .map_err(|_| RpcError::internal("internal error"))?
}

/// `connect.remove_device`: refuses the device here (which wins at once and keeps it out), and
/// asks the service to delete it if it was paired with a code, so its credential stops working.
pub(crate) async fn remove_device(
    state: &AppState,
    p: ConnectDeviceParams,
) -> Outcome<ConnectStatusResult> {
    let id = super::connect_device_id(&p.connect_device_id)?;
    {
        let state = state.clone();
        let id = id.clone();
        tokio::task::spawn_blocking(move || super::refuse_blocking(&state, &id))
            .await
            .map_err(|_| RpcError::internal("internal error"))??;
    }
    let active = state.connect.lock().active.clone();
    let mut deleted = false;
    if let Some(active) = active {
        match tokio::time::timeout(
            CALL_LIMIT,
            remove_paired_device(&active.cfg, &active.computer, &id),
        )
        .await
        {
            Ok(Ok(true)) => deleted = true,
            // Not one of this computer's paired devices: it stays refused, which is the removal.
            Ok(Ok(false)) => {}
            _ => tracing::warn!(
                "a device was refused here but could not be removed at the Connect service"
            ),
        }
    }
    if deleted {
        // The service has deleted it, so its credential works nowhere: nothing is left to refuse.
        // One that was in a list stays refused, because the list decides about its key.
        let state = state.clone();
        tokio::task::spawn_blocking(move || {
            if let Err(error) = state.store.forget_connect_device(&id) {
                tracing::error!(%error, "could not forget a removed Connect device");
            }
            match state.store.connect_refused() {
                Ok(refused) => *state.connect.refused() = super::Refused(refused),
                Err(error) => tracing::error!(%error, "could not read the refused devices"),
            }
            state.connect.publish_blocking();
        })
        .await
        .map_err(|_| RpcError::internal("internal error"))?;
    }
    status(state).await
}
