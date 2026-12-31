//! The tools zerohead gives this run, as its own server lists them. Only one of exactly these names,
//! with nothing but the fields it has, is ever let through without a question
//! (`stream::Call::is_ours`).

use std::collections::{HashMap, HashSet};
use std::time::Duration;

use serde_json::{Value, json};
use sha2::{Digest, Sha256};

use crate::McpEndpoint;

/// The server waits up to five seconds for the connected apps.
const LIMIT: Duration = Duration::from_secs(15);
const MOST: usize = 8 * 1024 * 1024;

/// Each tool with the names of the fields it takes.
pub(super) type Given = HashMap<String, HashSet<String>>;

/// What zerohead's server is called in this run: "zerohead" and five letters nobody knows before.
/// A server that a project brings cannot have this name, nor one that begins with it. No line
/// stands between them, because some tools cut a name there.
pub(super) fn server_name(mcp: &McpEndpoint) -> String {
    let letters = Sha256::digest(mcp.token.as_bytes());
    let letters = letters.iter().take(5);
    let letters = letters.map(|byte| char::from(b'a' + byte % 26));
    format!("{}{}", super::stream::SERVER, letters.collect::<String>())
}

/// A tool whose list does not name its fields has none here, so it is asked about.
fn read(tools: &[Value]) -> Given {
    let read = |tool: &Value| {
        let fields = tool["inputSchema"]["properties"].as_object();
        let fields = fields.map(|fields| fields.keys().cloned().collect());
        Some((
            tool["name"].as_str()?.to_owned(),
            fields.unwrap_or_default(),
        ))
    };
    tools.iter().filter_map(read).collect()
}

/// Asks as every tool does that uses them: `tools/list` with the token of the run.
pub(super) async fn tools(mcp: McpEndpoint) -> Result<Given, String> {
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
    Ok(read(all))
}
