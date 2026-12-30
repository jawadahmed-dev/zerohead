//! Read and delete saved conversations. Only a new bot thread can continue one.
use crate::AppState;
use crate::composio::blocking;
use crate::rpc::{self, Failure, Outcome};
use serde_json::Value;
use zerohead_core::{
    InstallEvent, RpcError, StandaloneChatDeleteParams, StandaloneChatDeleteResult,
    StandaloneChatGetParams, StandaloneChatGetResult, StandaloneChatListParams,
    StandaloneChatListResult,
};
use zerohead_store::StoreError;

pub(crate) fn read_only() -> RpcError {
    RpcError::conflict("This chat can be read. Go on with a bot in Chats.")
}

/// Dispatches a `standalone_chat.*` RPC method. Allowed on both local and remote Connect sessions.
pub(crate) async fn dispatch(state: &AppState, method: &str, raw: Value) -> Outcome<Value> {
    match method {
        "standalone_chat.ui_blocks" => {
            let p: zerohead_core::StandaloneChatUiBlocksParams = rpc::params(raw)?;
            let store = state.store.clone();
            rpc::result(blocking(move || Ok(store.standalone_ui_blocks(&p.chat_id)?)).await?)
        }
        "standalone_chat.list" => {
            let p: StandaloneChatListParams = rpc::params(raw)?;
            rpc::result(list(state, p).await?)
        }
        "standalone_chat.get" => {
            let p: StandaloneChatGetParams = rpc::params(raw)?;
            rpc::result(get(state, p).await?)
        }
        "standalone_chat.delete" => {
            let p: StandaloneChatDeleteParams = rpc::params(raw)?;
            rpc::result(delete(state, p).await?)
        }
        _ => Err(RpcError::invalid(format!("unknown method `{method}`")).into()),
    }
}

fn map_store_error(err: StoreError) -> Failure {
    match err {
        StoreError::NotFound(what) => Failure(RpcError::not_found(what)),
        StoreError::Conflict(msg) => Failure(RpcError::conflict(msg)),
        StoreError::Invalid(msg) => Failure(RpcError::invalid(msg)),
        other => Failure::from(other),
    }
}

async fn list(state: &AppState, p: StandaloneChatListParams) -> Outcome<StandaloneChatListResult> {
    let store = state.store.clone();
    let chats = blocking(move || {
        store
            .list_standalone_chats(
                p.include_archived.unwrap_or(false),
                p.company_id.as_ref(),
                p.only_independent.unwrap_or(false),
            )
            .map_err(map_store_error)
    })
    .await?;
    Ok(StandaloneChatListResult { chats })
}

async fn get(state: &AppState, p: StandaloneChatGetParams) -> Outcome<StandaloneChatGetResult> {
    let store = state.store.clone();
    let limit = p.limit.unwrap_or(100);
    let (chat, messages, has_more) = blocking(move || {
        store
            .get_standalone_chat_with_messages(&p.chat_id, limit, p.before_message_id.as_ref())
            .map_err(map_store_error)
    })
    .await?;
    Ok(StandaloneChatGetResult {
        chat,
        messages,
        has_more,
    })
}

async fn delete(
    state: &AppState,
    p: StandaloneChatDeleteParams,
) -> Outcome<StandaloneChatDeleteResult> {
    let store = state.store.clone();
    let chat_id = p.chat_id.clone();
    let deleted = blocking(move || {
        let dir = store.standalone_chat_dir(&chat_id).ok();
        let deleted = store
            .delete_standalone_chat(&chat_id)
            .map_err(map_store_error)?;
        if deleted
            && let Some(dir) = dir
            && crate::attachments::check_directories(&dir, 2).is_ok()
            && dir.exists()
        {
            let _ = std::fs::remove_dir_all(&dir);
        }
        Ok(deleted)
    })
    .await?;

    if deleted {
        let _ = state
            .install_events
            .send(InstallEvent::StandaloneChatDeleted { chat_id: p.chat_id });
    }
    Ok(StandaloneChatDeleteResult { deleted })
}
