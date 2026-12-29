//! The names of the tools zerohead gives this run, as its own server lists them. Only one of
//! exactly these names is ever let through without a question (`stream::Call::is_ours`).

use std::time::Duration;

use serde_json::{Value, json};

use crate::McpEndpoint;

/// The server waits up to five seconds for the connected apps.
const LIMIT: Duration = Duration::from_secs(15);
const MOST: usize = 8 * 1024 * 1024;

/// Asks as every tool does that uses them: `tools/list` with the token of the run.
pub(super) async fn tools(mcp: McpEndpoint) -> Result<Vec<String>, String> {
    let words = |error: reqwest::Error| error.without_url().to_string();
    let client = reqwest::Client::builder()
        // The token goes to this address and to no other one.
        .redirect(reqwest::redirect::Policy::none())
        .no_proxy()
        .timeout(LIMIT)
        .build()
        .map_err(words)?;
    let body = json!({"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}});
    let mut answer = client
        .post(&mcp.url)
        .bearer_auth(&mcp.token)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .body(body.to_string())
        .send()
        .await
        .and_then(reqwest::Response::error_for_status)
        .map_err(words)?;
    let mut bytes = Vec::new();
    while let Some(chunk) = answer.chunk().await.map_err(words)? {
        if bytes.len() + chunk.len() > MOST {
            return Err("the list is too long".to_owned());
        }
        bytes.extend_from_slice(&chunk);
    }
    let answer: Value = serde_json::from_slice(&bytes).map_err(|error| error.to_string())?;
    let all = answer["result"]["tools"].as_array().ok_or("no list")?;
    let names = all.iter().filter_map(|tool| tool["name"].as_str());
    Ok(names.map(str::to_owned).collect())
}
