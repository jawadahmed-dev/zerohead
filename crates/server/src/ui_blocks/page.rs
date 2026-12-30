//! Only a card ID crosses from an untrusted request to the attachment store. In particular
//! the source is never an ordinary attachment visible to subsequent runs.
use super::*;
use crate::attachments::{self, PathPolicy};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

fn source(
    state: &AppState,
    ctx: &RunContext,
    task: &Task,
    html: Option<Value>,
    path: Option<Value>,
) -> Result<String, String> {
    let text = match (html, path) {
        (Some(Value::String(text)), None) => text,
        (None, Some(Value::String(path))) => {
            let root_dir = ctx
                .cwd
                .as_deref()
                .ok_or("A page file needs a run folder.")?;
            let confined =
                attachments::resolve_and_check_path(&path, &PathPolicy::Confined { root_dir })?;
            let company = state.store.company_dir(&ctx.company_id);
            let mut allowed = vec![
                company.join("agents").join(ctx.agent_id.as_str()),
                company.join("worktrees").join(task.id.as_str()),
            ];
            let db = state
                .store
                .company(&ctx.company_id)
                .map_err(|_| "Company unavailable.")?;
            allowed.extend(
                db.list_projects()
                    .map_err(|_| "Projects unavailable.")?
                    .into_iter()
                    .map(|p| PathBuf::from(p.path.trim()))
                    .filter(|p| p.is_absolute()),
            );
            let checked = attachments::resolve_and_check_path(
                &path,
                &PathPolicy::Company {
                    data_dir: state.store.root(),
                    allowed_in_data_dir: allowed,
                    run_cwd: Some(root_dir),
                },
            )?;
            if checked != confined {
                return Err("Page must be inside the run folder.".into());
            }
            if !checked.symlink_metadata().is_ok_and(|m| m.is_file()) {
                return Err("Expected a regular file inside the run folder.".into());
            }
            let file = attachments::open_checked(&checked)?;
            if !file
                .metadata()
                .is_ok_and(|m| m.is_file() && m.len() <= PAGE_BYTES as u64)
            {
                return Err("Expected a regular file up to 512 KiB.".into());
            }
            let mut text = String::new();
            file.take(PAGE_BYTES as u64 + 1)
                .read_to_string(&mut text)
                .map_err(|_| "Cannot read this page as UTF-8.")?;
            text
        }
        _ => return Err("Give exactly one of html or path.".into()),
    };
    if text.len() > PAGE_BYTES || text.trim().is_empty() {
        return Err("Give a non-empty page up to 512 KiB.".into());
    }
    Ok(text)
}

fn folder(dir: &Path, name: &str) -> Option<PathBuf> {
    if name.is_empty()
        || !name
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || b"_-".contains(&c))
    {
        return None;
    }
    let path = dir.join("pages").join(name);
    attachments::check_directories(&path, 5).ok()?;
    Some(path)
}

fn picture(width: u32, dark: bool, photocopy: bool) -> String {
    // The original four names are Ashfall, including in earlier backups.
    let look = if photocopy { "photocopy-" } else { "" };
    format!("{look}{width}-{}.png", if dark { "dark" } else { "light" })
}

pub(crate) fn remove(dir: &Path, name: &str) -> bool {
    let Some(path) = folder(dir, name) else {
        return false;
    };
    // Never recursively remove a directory named by a restored database.
    let previews = [360, 728].into_iter().flat_map(|width| {
        [false, true]
            .into_iter()
            .flat_map(move |dark| [false, true].map(|photocopy| picture(width, dark, photocopy)))
    });
    for file in std::iter::once("source".to_owned()).chain(previews) {
        if let Err(e) = std::fs::remove_file(path.join(file))
            && e.kind() != std::io::ErrorKind::NotFound
        {
            return false;
        }
    }
    std::fs::remove_dir(path)
        .err()
        .is_none_or(|e| e.kind() == std::io::ErrorKind::NotFound)
}

/// Only at startup while server.lock is held and no run can be writing a page.
pub(crate) fn sweep(
    store: &zerohead_store::Store,
    company: &CompanyId,
) -> zerohead_store::Result<()> {
    let dir = store.company_attachments_dir(company);
    let pages = dir.join("pages");
    attachments::check_directories(&pages, 4)?;
    if !pages.try_exists()? {
        return Ok(());
    }
    let keep = store.company(company)?.page_ids()?;
    for entry in std::fs::read_dir(pages)? {
        let entry = entry?;
        if !entry.file_type()?.is_dir() {
            continue;
        }
        let Some(name) = entry.file_name().to_str().map(str::to_owned) else {
            continue;
        };
        if !keep.contains(&name) && !remove(&dir, &name) {
            tracing::warn!(company = %company, "could not remove an unfinished page");
        }
    }
    Ok(())
}

pub(crate) fn read(state: &AppState, p: UiBlocksReadPageParams) -> Outcome<AttachmentsReadResult> {
    let missing = || RpcError::not_found("Page not found.");
    let (b, _) = state.store.company(&p.company_id)?.ui_block(&p.block_id)?;
    let UiBlockPayload::Page { .. } = b.payload else {
        return Err(missing().into());
    };
    if b.company_id != p.company_id || b.kind != UiBlockKind::Page {
        return Err(missing().into());
    }
    let dir = folder(
        &state.store.company_attachments_dir(&p.company_id),
        b.id.as_str(),
    )
    .ok_or_else(missing)?;
    let file = dir.join("source");
    let base = std::fs::canonicalize(state.store.root()).map_err(|_| missing())?;
    let relative = file
        .strip_prefix(state.store.root())
        .map_err(|_| missing())?;
    let opened = attachments::open_checked(&base.join(relative)).map_err(|_| missing())?;
    attachments::read_chunk(
        opened,
        "application/octet-stream".into(),
        p.offset,
        MAX_ATTACHMENT_CHUNK_BYTES as usize,
    )
}

fn save(path: &Path, bytes: &[u8]) -> Result<(), String> {
    attachments::create_private_file(path)?
        .write_all(bytes)
        .map_err(|_| "Could not save the page.".into())
}

pub(crate) fn present(
    state: &AppState,
    db: &CompanyDb,
    ctx: &RunContext,
    task: &Task,
    mut input: Value,
) -> Result<String, String> {
    let block = input["block"].as_object_mut().ok_or("Expected a page.")?;
    let html = block.remove("html");
    let path = block.remove("path");
    let mut args: Present =
        serde_json::from_value(input).map_err(|_| "Expected a page with title and about.")?;
    if args.wait_for_owner {
        return Err("A page cannot wait for an answer.".into());
    }
    validation::validate(&mut args.block).map_err(|e| e.0.message)?;
    db.check_page_turn(&ctx.run_id).map_err(|e| e.to_string())?;
    let text = source(state, ctx, task, html, path)?;
    let id = UiBlockId::new();
    let dir = state.store.company_attachments_dir(&ctx.company_id);
    let dest = folder(&dir, id.as_str()).ok_or("Cannot save the page here.")?;
    std::fs::create_dir_all(dir.join("pages"))
        .and_then(|_| std::fs::create_dir(&dest))
        .map_err(|_| "Could not create a page folder.")?;
    let result = (|| {
        save(&dest.join("source"), text.as_bytes())?;
        super::present(state, db, ctx, task, args, id.clone()).map_err(|e| e.0.message)?;
        Ok(format!("Presented card {id}.{}", hint(&text)))
    })();
    if result.is_err() {
        remove(&dir, id.as_str());
    }
    result
}

// A hint only. The viewer enforces its own allowlist. Never quote page data in a tool reply.
fn hint(text: &str) -> &'static str {
    let lower = text.to_ascii_lowercase();
    if lower.contains("@import")
        || lower.contains("@font-face")
        || lower.split('<').skip(1).any(|part| {
            let tag = part.split('>').next().unwrap_or_default();
            ["script", "img", "link"]
                .iter()
                .any(|name| tag.starts_with(name))
                && tag.split('=').skip(1).any(|attr| {
                    let url = attr.trim_start().trim_start_matches(['\'', '"']);
                    url.starts_with("//") || url.starts_with("https:") || url.starts_with("http:")
                })
        })
        || lower.split("url(").skip(1).any(|url| {
            let url = url.trim_start().trim_start_matches(['\'', '"']);
            ["http:", "https:", "//"]
                .iter()
                .any(|prefix| url.starts_with(prefix))
        })
    {
        zerohead_core::PAGE_OFFLINE_HINT
    } else {
        ""
    }
}
