//! Health, tracker deliveries and the download link at old app addresses.
use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use axum::http::{Uri, header};
use axum::response::{Html, IntoResponse, Response};
use zerohead_core::rpc::{ErrorBody, Health};
use zerohead_core::{ErrorCode, RpcError};

use crate::AppState;

pub(crate) async fn health() -> Json<Health> {
    Json(Health {
        ok: true,
        version: zerohead_core::version().to_owned(),
    })
}

pub(crate) async fn not_found() -> Response {
    error(RpcError::not_found("no such API route"))
}

/// An error as an HTTP response with the matching status.
pub(crate) fn error(error: RpcError) -> Response {
    let status = match error.code {
        ErrorCode::Unauthenticated => StatusCode::UNAUTHORIZED,
        ErrorCode::Forbidden => StatusCode::FORBIDDEN,
        ErrorCode::NotFound => StatusCode::NOT_FOUND,
        ErrorCode::Invalid => StatusCode::BAD_REQUEST,
        ErrorCode::Conflict => StatusCode::CONFLICT,
        ErrorCode::BudgetExceeded => StatusCode::PAYMENT_REQUIRED,
        ErrorCode::BudgetFault => StatusCode::LOCKED,
        ErrorCode::Internal => StatusCode::INTERNAL_SERVER_ERROR,
    };
    (status, Json(ErrorBody { error })).into_response()
}

/// The old web app has a service worker, which shows that app from the browser's own cache without
/// asking this server. A browser keeps such a worker when its file is gone, so this one takes its
/// place, drops the cache, removes itself and opens the page again. Drafts are left alone.
const RETIRE: &str = "async function dropCache() {
  await Promise.allSettled((await caches.keys()).map(name => caches.delete(name)));
}
self.addEventListener('install', event => event.waitUntil(Promise.all([self.skipWaiting(), dropCache()])));
self.addEventListener('fetch', event => {
  if (event.request.mode === 'navigate') event.respondWith(fetch(event.request));
});
self.addEventListener('activate', event => event.waitUntil((async () => {
  await self.clients.claim();
  const windows = await self.clients.matchAll({type: 'window'});
  await dropCache();
  await self.registration.unregister();
  await Promise.allSettled(windows.map(client => client.navigate(client.url)));
})()));
";

/// Never return HTML in place of a stale script or stylesheet. Only navigations
/// can get the download page, and no part of the address is copied into it.
pub(crate) async fn download(method: axum::http::Method, uri: Uri) -> Response {
    let path = uri.path();
    let reads = matches!(method, axum::http::Method::GET | axum::http::Method::HEAD);
    if reads && path == "/sw.js" {
        return (
            [
                (header::CONTENT_TYPE, "text/javascript; charset=utf-8"),
                (header::CACHE_CONTROL, "no-store"),
                (header::CONTENT_SECURITY_POLICY, "default-src 'none'"),
                (header::X_CONTENT_TYPE_OPTIONS, "nosniff"),
            ],
            RETIRE,
        )
            .into_response();
    }
    if !reads
        || path == "/assets"
        || path.starts_with("/assets/")
        || (path != "/index.html"
            && path
                .rsplit('/')
                .next()
                .is_some_and(|name| name.contains('.'))
            && !path.starts_with("/memory/page/"))
    {
        return StatusCode::NOT_FOUND.into_response();
    }
    ([(header::CACHE_CONTROL,"no-store"),(header::CONTENT_SECURITY_POLICY,"default-src 'none'; base-uri 'none'; frame-ancestors 'none'"),(header::REFERRER_POLICY,"no-referrer")], Html(r#"<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>zerohead has a new app</title>
<main><h1>zerohead has a new app</h1>
<p>Using the zerohead desktop app? Close its window. The new app installs itself and takes its place.</p>
<p><a href="https://zerohead.app/docs/get-started/install">Download zerohead</a></p></main></html>"#)).into_response()
}

/// Signed tracker deliveries are hints only. Keep the token, headers and body out of logs.
pub(crate) async fn tracker_webhook(
    State(state): State<AppState>,
    axum::extract::Path(token): axum::extract::Path<String>,
    headers: axum::http::HeaderMap,
    body: axum::body::Bytes,
) -> StatusCode {
    if token.len() != 64 || !token.bytes().all(|b| b.is_ascii_hexdigit()) {
        return StatusCode::NOT_FOUND;
    }
    {
        let mut recent = state.tracker_deliveries.lock().await;
        recent.retain(|at| at.elapsed() < std::time::Duration::from_secs(1));
        if recent.len() >= 32 {
            return StatusCode::TOO_MANY_REQUESTS;
        }
        recent.push(std::time::Instant::now());
    }
    tokio::task::spawn_blocking(move || crate::trackers::delivery(&state, &token, &headers, &body))
        .await
        .unwrap_or(StatusCode::SERVICE_UNAVAILABLE)
}
