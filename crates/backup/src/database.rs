//! SQLite owns the snapshot, including any pages still in the WAL. Remove machine-specific
//! rows and repack before archiving: a DELETE alone could leave their bytes on free pages.

use std::{fs, path::Path};

use rusqlite::{
    Connection, OpenFlags,
    backup::{Backup, StepResult},
};
use zerohead_core::{HoldReason, OutsideFolder, RestoreCheck, RestoreChecklist};
use zerohead_store::Store;

use crate::{Error, Progress, Result, catalog::safe};

pub(crate) fn contains_data(path: &Path) -> Result<bool> {
    let db = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
    for table in [
        "standalone_chats",
        "personal_skill_sources",
        "openrouter_config",
        "voice_config",
        "composio_config",
        "chat_bridges",
        "operator_config",
        "update_state",
    ] {
        if db.query_row(&format!("SELECT EXISTS(SELECT 1 FROM {table})"), [], |r| {
            r.get::<_, bool>(0)
        })? {
            return Ok(true);
        }
    }
    Ok(db.query_row("SELECT EXISTS(SELECT 1 FROM settings WHERE key NOT LIKE 'connect_%' AND key NOT LIKE 'vapid_%' AND key NOT IN ('telemetry','desktop_time_zone'))",[], |r|r.get(0))?)
}

/// Copy the destination's *latest* signed-in state with the service stopped. Never attach
/// the source database to a live store. A restart during this phase repeats this transaction.
pub(crate) fn keep_account(old: &Path, next: &Path) -> Result<()> {
    let saved = old.join("instance.sqlite");
    let target = next.join("instance.sqlite");
    if !saved.is_file() || !target.is_file() {
        return Err(Error::Damaged);
    }
    let mut db = verified(&target)?;
    db.execute(
        "ATTACH DATABASE ?1 AS here",
        [saved.to_str().ok_or(Error::Unsafe)?],
    )?;
    let tx = db.transaction()?;
    let occupied: bool = tx.query_row("SELECT EXISTS(SELECT 1 FROM here.companies)", [], |r| {
        r.get(0)
    })?;
    let never_started = old.join(Store::RESTORE_HOLD).is_file()
        && tx.query_row(
            "SELECT EXISTS(SELECT 1 FROM here.agent_holds WHERE reason='restored')
         AND EXISTS(SELECT 1 FROM here.settings WHERE key='restore_checklist')
         AND NOT EXISTS(SELECT 1 FROM here.settings WHERE key='restore_started')",
            [],
            |r| r.get::<_, bool>(0),
        )?;
    if occupied && !never_started {
        return Err(Error::Companies);
    }
    for table in [
        "account",
        "account_last",
        "trust_entries",
        "trust_branch",
        "trust_rejected",
        "devices",
        "connect_devices",
        "push_subscriptions",
        "pairing_codes",
        "harness_connections",
        "harness_paths",
        "harness_details",
        "harness_commands",
        "model_catalogs",
        "browser_config",
    ] {
        tx.execute_batch(&format!(
            "DELETE FROM main.{table}; INSERT INTO main.{table} SELECT * FROM here.{table};"
        ))?;
    }
    // Never erase the fact that either installation had a list. The destination's
    // account wins when both did, even if its owner has since signed out.
    tx.execute_batch("INSERT OR REPLACE INTO main.had_list SELECT * FROM here.had_list;
        INSERT OR REPLACE INTO main.settings SELECT * FROM here.settings WHERE key LIKE 'connect_%' OR key LIKE 'vapid_%' OR key='desktop_time_zone';
        INSERT OR IGNORE INTO main.voice_config(id,mode,provider,whisper_path,whisper_model_path,updated_at)
           SELECT id,'off',provider,whisper_path,whisper_model_path,updated_at FROM here.voice_config;
        UPDATE main.voice_config SET whisper_path=(SELECT whisper_path FROM here.voice_config),
          whisper_model_path=(SELECT whisper_model_path FROM here.voice_config),
          mode=CASE WHEN EXISTS(SELECT 1 FROM here.voice_config WHERE mode='local') THEN 'local' ELSE mode END;
        UPDATE main.chat_bridges AS b SET config_json=json_set(b.config_json,'$.whisper_path',
          (SELECT json_extract(h.config_json,'$.whisper_path') FROM here.chat_bridges h WHERE h.platform=b.platform));
        INSERT OR REPLACE INTO main.agent_holds SELECT * FROM here.agent_holds WHERE reason IN ('removed','closed','signed_out','elsewhere');")?;
    let mut list: RestoreChecklist = serde_json::from_str(&tx.query_row(
        "SELECT value FROM main.settings WHERE key='restore_checklist'",
        [],
        |r| r.get::<_, String>(0),
    )?)
    .map_err(|_| Error::Damaged)?;
    let connected = strings(&tx, "SELECT harness FROM main.harness_connections")?;
    list.ai_tools.retain(|kind| !connected.contains(kind));
    {
        let mut tools=tx.prepare("SELECT c.harness,c.path,coalesce(d.args,'[]') FROM main.harness_connections c LEFT JOIN main.harness_details d USING(harness)")?;
        let mut rows = tools.query([])?;
        while let Some(row) = rows.next()? {
            let mut command = vec![row.get::<_, String>(1)?];
            if let Some(zerohead_core::AdapterKind::Acp(kind)) =
                zerohead_core::parse_enum(&row.get::<_, String>(0)?)
            {
                command.extend(
                    zerohead_runner::acp::tool(kind)
                        .start
                        .iter()
                        .map(|s| s.to_string()),
                );
            }
            let args: Vec<String> =
                serde_json::from_str(&row.get::<_, String>(2)?).map_err(|_| Error::Damaged)?;
            command.extend(args);
            list.programs
                .push(serde_json::to_string(&command).map_err(|_| Error::Damaged)?);
        }
    }
    list.programs.extend(strings(&tx,"SELECT binary_path FROM main.browser_config WHERE binary_path IS NOT NULL UNION SELECT whisper_path FROM main.voice_config WHERE whisper_path IS NOT NULL UNION SELECT json_extract(config_json,'$.whisper_path') FROM main.chat_bridges WHERE json_extract(config_json,'$.whisper_path') IS NOT NULL")?);
    list.programs.sort();
    list.programs.dedup();
    tx.execute(
        "UPDATE main.settings SET value=?1 WHERE key='restore_checklist'",
        [serde_json::to_string(&list).map_err(|_| Error::Damaged)?],
    )?;
    tx.commit()?;
    db.execute_batch("PRAGMA main.wal_checkpoint(TRUNCATE); DETACH DATABASE here;")?;
    Ok(())
}

const PRIVATE: &str = "
    DELETE FROM push_subscriptions;
    DELETE FROM connect_devices;
    DELETE FROM pairing_codes;
    DELETE FROM devices;
    DELETE FROM account;
    DELETE FROM account_last;
    DELETE FROM trust_entries;
    DELETE FROM agent_holds;
    DELETE FROM settings WHERE key LIKE 'connect_%' OR key LIKE 'vapid_%' OR key IN ('restore_checklist','restore_started','desktop_time_zone');
    DELETE FROM harness_details; DELETE FROM harness_paths; DELETE FROM harness_commands; DELETE FROM model_catalogs;
    UPDATE harness_connections SET path='',settings_file=NULL;
    UPDATE browser_config SET binary_path=NULL;
    UPDATE voice_config SET whisper_path=NULL,whisper_model_path=NULL;
    UPDATE chat_bridges SET config_json=json_remove(config_json,'$.whisper_path');
    INSERT OR REPLACE INTO update_state(id,mode) SELECT id,mode FROM update_state;
    UPDATE settings SET value=json_remove(value,'$.install_id','$.sent_at') WHERE key='telemetry' AND json_valid(value);
    UPDATE standalone_chats SET harness_session_id=NULL;
    DELETE FROM chat_callbacks;
    DELETE FROM chat_deliveries; DELETE FROM chat_inbound_seen; DELETE FROM chat_rate_limits;
    UPDATE chat_bridges SET paired_chat_id=NULL,paired_user_id=NULL,paired_label=NULL,paired_at=NULL,
        pair_code_hash=NULL, pair_code_expires_at=NULL, hook_url=NULL;
    UPDATE composio_config SET triggers_on=0,triggers_since=NULL,webhook_subscription_id=NULL,webhook_secret_sealed=NULL;
";

fn clear_local_data(db: &Connection) -> Result<()> {
    db.execute_batch(PRIVATE)?;
    // Earlier installations can lack the queue. Never move a signed delivery, alternate
    // list or rejected list head to the computer that is being set up.
    for table in ["trust_branch", "trust_rejected", "chat_kept_hooks"] {
        if db.table_exists(Some("main"), table)? {
            db.execute(&format!("DELETE FROM {table}"), [])?;
        }
    }
    Ok(())
}

fn address(label: &str, raw: &str) -> String {
    let Ok(mut url) = url::Url::parse(raw) else {
        return format!("{label}: Check this address before starting.");
    };
    let _ = url.set_username("");
    let _ = url.set_password(None);
    if url.query().is_some() {
        url.set_query(Some("…"));
    }
    url.set_fragment(None);
    format!("{label}: {url}")
}

fn destinations(db: &Connection, sql: &str, list: &mut RestoreChecklist) -> Result<()> {
    let mut stmt = db.prepare(sql)?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        let label: String = row.get(0)?;
        if let Some(raw) = row.get::<_, Option<String>>(1)?.filter(|s| !s.is_empty()) {
            list.addresses.push(address(&label, &raw));
        }
    }
    Ok(())
}

pub(crate) fn strings(db: &Connection, sql: &str) -> Result<Vec<String>> {
    let mut stmt = db.prepare(sql)?;
    Ok(stmt
        .query_map([], |r| r.get(0))?
        .collect::<rusqlite::Result<_>>()?)
}

fn copy(from: &Path, to: &Path, progress: &Progress<'_>) -> Result<Connection> {
    if from.canonicalize()? != from || !from.is_file() {
        return Err(Error::Unsafe);
    }
    fs::create_dir_all(to.parent().ok_or(Error::Unsafe)?)?;
    let source = Connection::open_with_flags(
        from,
        OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NOFOLLOW,
    )?;
    source.execute_batch("BEGIN; SELECT count(*) FROM sqlite_master")?;
    let mut target = Connection::open(to)?;
    let backup = Backup::new(&source, &mut target)?;
    loop {
        progress.poll()?;
        match backup.step(256)? {
            StepResult::Done => break,
            StepResult::More => (),
            _ => return Err(Error::Damaged),
        }
    }
    drop(backup);
    target.execute_batch("PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON;")?;
    Ok(target)
}

pub(crate) fn snapshot(
    root: &Path,
    dest: &Path,
    progress: &Progress<'_>,
) -> Result<(zerohead_store::ServerIdentity, Vec<String>)> {
    copy(
        &root.join("instance.sqlite"),
        &dest.join("instance.sqlite"),
        progress,
    )
    .map_err(|e| {
        if matches!(e, Error::Cancelled) {
            e
        } else {
            Error::Source("the installation settings and history".into())
        }
    })?;
    // The service might never have started since an update. Check the original layout,
    // then run the store's migrations only inside the private staging directory.
    let instance = dest.join("instance.sqlite");
    zerohead_store::check_backup_schema(&instance, false)
        .map_err(|_| Error::Schema("The installation".into()))?;
    let staged = Store::open(dest)?;
    let identity = staged.server_identity()?;
    let companies = staged.list_companies()?;
    if companies.is_empty() {
        return Err(Error::Empty);
    }
    for company in companies {
        let id = company.id.as_str();
        if !safe(id) {
            return Err(Error::Unsafe);
        }
        let path = format!("companies/{id}/company.sqlite");
        let to = dest.join(&path);
        copy(&root.join(&path), &to, progress).map_err(|e| match e {
            Error::Cancelled => e,
            _ => Error::Company(company.name.clone()),
        })?;
        zerohead_store::check_backup_schema(&to, true)
            .map_err(|_| Error::Schema(company.name.clone()))?;
        staged
            .company(&company.id)
            .map_err(|_| Error::Company(company.name))?;
    }
    // Close every WAL before measuring or reading any single-file snapshot.
    drop(staged);
    let db = Connection::open(&instance)?;
    db.execute_batch("PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON;")?;
    clear_local_data(&db)?;
    // ANALYZE rows can hold samples of the data we just removed. They are optional,
    // and SQLite will rebuild them locally when needed.
    for table in [
        "sqlite_stat1",
        "sqlite_stat2",
        "sqlite_stat3",
        "sqlite_stat4",
    ] {
        if db.table_exists(Some("main"), table)? {
            db.execute(&format!("DELETE FROM {table}"), [])?;
        }
    }
    db.execute_batch("VACUUM")?;
    let ids = strings(&db, "SELECT id FROM companies ORDER BY id")?;
    Ok((identity, ids))
}

pub(crate) struct Changes {
    pub id: String,
    pub title: String,
    pub project: String,
    pub base: String,
}

pub(crate) fn project_data(path: &Path) -> Result<(Vec<OutsideFolder>, Vec<Changes>)> {
    let db = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
    let mut stmt = db.prepare("SELECT name,path FROM projects WHERE path<>'' ORDER BY id")?;
    let folders = stmt
        .query_map([], |r| {
            Ok(OutsideFolder {
                project: r.get(0)?,
                path: r.get(1)?,
            })
        })?
        .collect::<rusqlite::Result<_>>()?;
    let mut stmt = db.prepare(
        "SELECT task_id,title,projects.name,w.base_branch FROM task_worktrees w JOIN tasks ON tasks.id=w.task_id
         JOIN projects ON projects.id=w.project_id ORDER BY w.task_id",
    )?;
    let tasks = stmt
        .query_map([], |r| {
            Ok(Changes {
                id: r.get(0)?,
                title: r.get(1)?,
                project: r.get(2)?,
                base: r.get(3)?,
            })
        })?
        .collect::<rusqlite::Result<_>>()?;
    Ok((folders, tasks))
}

fn verified(path: &Path) -> Result<Connection> {
    if !path.is_file() {
        return Err(Error::Damaged);
    }
    let db = Connection::open(path)?;
    db.execute_batch("PRAGMA trusted_schema=OFF;")?;
    if db.query_row("PRAGMA quick_check(1)", [], |r| r.get::<_, String>(0))? != "ok" {
        return Err(Error::Damaged);
    }
    Ok(db)
}

// The data directory can contain a mix of flat and kind-specific attachment paths. Keep
// their database references usable when a name needed a portable spelling.
fn attachments(db: &Connection, info: &RestoreCheck, company: Option<&str>) -> Result<()> {
    for rename in &info.renamed {
        let path = rename.saved_as.split('/').collect::<Vec<_>>();
        let Some((_, original)) = rename.original.split_once("/attachments/") else {
            continue;
        };
        let Some((_, saved)) = rename.saved_as.split_once("/attachments/") else {
            continue;
        };
        match (company, path.as_slice()) {
            (Some(id), ["companies", owner, "attachments", ..]) if id == *owner => {
                db.execute(
                    "UPDATE attachments SET file_name=?1 WHERE file_name=?2",
                    [saved, original],
                )?;
            }
            (None, ["chats", chat, "attachments", ..]) => {
                db.execute("UPDATE standalone_chat_attachments SET file_name=?1 WHERE file_name=?2 AND chat_id=?3", [saved,original,*chat])?;
            }
            _ => (),
        }
    }
    let names = if company.is_some() {
        "SELECT id FROM agents UNION ALL SELECT id FROM tasks UNION ALL SELECT id FROM runs"
    } else {
        "SELECT id FROM standalone_chats"
    };
    let mut stmt = db.prepare(names)?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        if !safe(&row.get::<_, String>(0)?) {
            return Err(Error::Unsafe);
        }
    }
    let table = if company.is_some() {
        "attachments"
    } else {
        "standalone_chat_attachments"
    };
    let mut stmt = db.prepare(&format!(
        "SELECT kind,file_name FROM {table} WHERE file_name IS NOT NULL"
    ))?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        let kind: String = row.get(0)?;
        let name: String = row.get(1)?;
        let leaf = match name.split_once('/') {
            None => name.as_str(),
            Some((folder, leaf))
                if matches!(
                    (kind.as_str(), folder),
                    ("image", "images")
                        | ("video", "videos")
                        | ("audio", "audio")
                        | ("document", "documents")
                ) =>
            {
                leaf
            }
            _ => return Err(Error::Unsafe),
        };
        if !safe(leaf) || leaf.contains("..") {
            return Err(Error::Unsafe);
        }
    }
    Ok(())
}

/// No connection to the live install is used here. Only open a company's DB after validating
/// its ID: IDs read from SQLite are strings, not necessarily well-formed UUIDs.
pub(crate) fn migrate(root: &Path, info: &RestoreCheck, progress: &Progress<'_>) -> Result<()> {
    let instance = root.join("instance.sqlite");
    zerohead_store::check_backup_schema(&instance, false)
        .map_err(|_| Error::Schema("The installation".into()))?;
    let db = Connection::open_with_flags(&instance, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
    let ids = strings(&db, "SELECT id FROM companies")?;
    if ids.is_empty() {
        return Err(Error::Empty);
    }
    for id in &ids {
        if !safe(id) {
            return Err(Error::Unsafe);
        }
        let name = format!("companies/{id}/company.sqlite");
        let display: String =
            db.query_row("SELECT name FROM companies WHERE id=?1", [id], |row| {
                row.get(0)
            })?;
        zerohead_store::check_backup_schema(&root.join(&name), true)
            .map_err(|_| Error::Schema(display.clone()))?;
        drop(verified(&root.join(&name)).map_err(|_| Error::Company(display))?);
    }
    drop(db);
    drop(verified(&instance).map_err(|_| Error::Company("The installation".into()))?);
    let store = Store::open(root)?;
    let identity = store.server_identity()?;
    if identity.server_id != info.server_id || identity.epoch != info.epoch {
        return Err(Error::Damaged);
    }
    let mut list = RestoreChecklist {
        server_id: identity.server_id,
        epoch: identity.epoch,
        held: true,
        computer: info.computer.clone(),
        uncommitted: info.uncommitted.clone(),
        renamed: info.renamed.clone(),
        ..Default::default()
    };
    let db = verified(&instance)?;
    clear_local_data(&db)?;
    attachments(&db, info, None)?;
    list.whatsapp = db.query_row(
        "SELECT EXISTS(SELECT 1 FROM chat_bridges WHERE platform='whatsapp')",
        [],
        |r| r.get(0),
    )?;
    list.whisper = db.query_row(
        "SELECT EXISTS(SELECT 1 FROM voice_config WHERE mode='local')",
        [],
        |r| r.get(0),
    )?;
    list.browser = db.query_row("SELECT EXISTS(SELECT 1 FROM browser_config)", [], |r| {
        r.get(0)
    })?;
    list.ai_tools = strings(&db, "SELECT harness FROM harness_connections")?;
    list.linked_skills = strings(&db, "SELECT path FROM personal_skill_sources")?;
    list.chat_bridges = strings(&db, "SELECT platform FROM chat_bridges")?;
    destinations(
        &db,
        "SELECT 'Voice',api_url FROM voice_config UNION ALL SELECT platform,json_extract(config_json,'$.voice_api_url') FROM chat_bridges",
        &mut list,
    )?;
    if db.query_row(
        "SELECT EXISTS(SELECT 1 FROM composio_config WHERE calls_via='cli')",
        [],
        |r| r.get::<_, bool>(0),
    )? {
        list.apps.push("Composio".into());
    }
    db.execute_batch("DELETE FROM harness_connections; DELETE FROM harness_paths;
        DELETE FROM harness_commands; DELETE FROM model_catalogs; DELETE FROM personal_skill_sources;
        DELETE FROM browser_config; DELETE FROM chat_bridges WHERE platform='whatsapp';
        UPDATE voice_config SET whisper_path=NULL,whisper_model_path=NULL,mode=CASE WHEN mode='local' THEN 'off' ELSE mode END;
        UPDATE composio_config SET calls_via=NULL,cli_email=NULL WHERE calls_via='cli';")?;
    drop(db);
    for company in store.list_companies()? {
        progress.poll()?;
        if !safe(company.id.as_str()) {
            return Err(Error::Unsafe);
        }
        let path = store.company_dir(&company.id).join("company.sqlite");
        if !path.is_file() {
            return Err(Error::Damaged);
        }
        store.company(&company.id)?;
        let db = verified(&path)?;
        attachments(&db, info, Some(company.id.as_str()))?;
        list.project_folders.extend(project_data(&path)?.0);
        list.linked_skills
            .extend(strings(&db, "SELECT path FROM skill_sources")?);
        list.waiting_tasks += db.query_row(
            "SELECT count(DISTINCT task_id) FROM wakeups WHERE status='pending' AND task_id IS NOT NULL",
            [],
            |r| r.get::<_, u32>(0),
        )?;
        list.routines
            .extend(strings(&db, "SELECT title FROM routines WHERE paused=0")?);
        list.routines.extend(strings(&db,"SELECT name || ': every ' || heartbeat_interval_s || ' seconds' FROM agents WHERE heartbeat_interval_s>0 AND status='active'")?);
        destinations(
            &db,
            "SELECT name,url FROM connectors WHERE url<>''",
            &mut list,
        )?;
        list.addresses.extend(strings(&db,"SELECT name || ': SSH ' || json_extract(environment_config,'$.host') || coalesce(':' || json_extract(environment_config,'$.port'),'') FROM projects WHERE environment='ssh' AND json_extract(environment_config,'$.host') IS NOT NULL")?);
        let mut agents =
            db.prepare("SELECT name,adapter,adapter_config FROM agents WHERE status<>'deleted'")?;
        let mut rows = agents.query([])?;
        while let Some(row) = rows.next()? {
            let name: String = row.get(0)?;
            let adapter: String = row.get(1)?;
            let config: serde_json::Value =
                serde_json::from_str(&row.get::<_, String>(2)?).map_err(|_| Error::Damaged)?;
            if let Some(env) = config["env"].as_object() {
                list.environment_names
                    .extend(env.keys().map(|key| format!("{name}: {key}")));
            }
            if adapter == "process" {
                let program = match &config["command"] {
                    serde_json::Value::String(s) => s.clone(),
                    serde_json::Value::Array(words) if words.iter().all(|s| s.is_string()) => {
                        config["command"].to_string()
                    }
                    _ => return Err(Error::Company(company.name.clone())),
                };
                list.programs.push(format!("{name}: {program}"));
            }
            if adapter == "http" {
                list.addresses
                    .push(address(&name, config["url"].as_str().unwrap_or_default()));
            }
        }
        list.apps.extend(strings(
            &db,
            "SELECT name FROM connectors JOIN connector_sign_ins ON connector_id=id ORDER BY name",
        )?);
        list.triggers
            .extend(strings(&db, "SELECT name FROM triggers ORDER BY name")?);
        list.ai_tools.extend(strings(&db,
            "SELECT DISTINCT adapter FROM agents WHERE adapter NOT IN ('http','process') AND status<>'deleted'",
        )?);
        list.browser |= db.query_row(
            "SELECT EXISTS(SELECT 1 FROM agents WHERE browser_enabled=1)",
            [],
            |r| r.get::<_, bool>(0),
        )?;
        // Time spent in a saved file does not use up the owner's thirty days.
        db.execute(
            "UPDATE agents SET archived_at=?1 WHERE archived_at IS NOT NULL AND deleted_at IS NULL",
            [zerohead_core::now_ms()],
        )?;
        // A refresh may have been spent since the snapshot. Mark every direct sign-in stale
        // before the server can try even one renewal. Keep grants and sealed static keys.
        db.execute_batch(
            "DELETE FROM task_worktrees; DELETE FROM skill_sources;
            UPDATE agents SET adapter_config=json_remove(adapter_config,'$.command')
                WHERE adapter NOT IN ('http','process') AND json_valid(adapter_config);
            UPDATE projects SET path='',environment_config=json_remove(environment_config,'$.identity_file','$.extra_mounts'); UPDATE connector_sign_ins SET needs_sign_in=1,renewing=0;
            UPDATE triggers SET paused=1; UPDATE tracker_integrations SET webhook_enabled=0;
            UPDATE runs SET runtime_handle=NULL,pid=NULL,process_started_at=NULL;",
        )?;
    }
    list.ai_tools.sort();
    list.ai_tools.dedup();
    store.hold_agents(HoldReason::Restored, None)?;
    if !store
        .agent_holds()?
        .iter()
        .any(|h| h.reason == HoldReason::Restored)
    {
        return Err(Error::Damaged);
    }
    fs::File::create_new(root.join(Store::RESTORE_HOLD))?.sync_all()?;
    store.set_setting(
        "restore_checklist",
        &serde_json::to_string(&list).map_err(|_| Error::Damaged)?,
    )?;
    drop(store);
    Ok(())
}

#[test]
fn alternate_device_lists_do_not_travel() {
    let root = tempfile::tempdir().unwrap();
    drop(Store::open(root.path()).unwrap());
    let db = Connection::open(root.path().join("instance.sqlite")).unwrap();
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS trust_branch(number INTEGER PRIMARY KEY, entry BLOB, created_at INTEGER);
         CREATE TABLE IF NOT EXISTS trust_rejected(hash TEXT PRIMARY KEY);
         INSERT INTO trust_branch VALUES (1,x'00',1);
         INSERT INTO trust_rejected VALUES ('head');
         INSERT INTO chat_kept_hooks(body,received_at) VALUES(x'01',1);",
    ).unwrap();
    clear_local_data(&db).unwrap();
    for name in ["trust_branch", "trust_rejected", "chat_kept_hooks"] {
        let sql = format!("SELECT count(*) FROM {name}");
        let count: i64 = db.query_row(&sql, [], |r| r.get(0)).unwrap();
        assert_eq!(count, 0);
    }
    db.execute_batch("DROP TABLE chat_kept_hooks; PRAGMA user_version=29;")
        .unwrap();
    clear_local_data(&db).unwrap();
    drop(db);
    zerohead_store::check_backup_schema(
        &root.path().canonicalize().unwrap().join("instance.sqlite"),
        false,
    )
    .unwrap();
    drop(Store::open(root.path()).unwrap());
    let migrated = Connection::open(root.path().join("instance.sqlite")).unwrap();
    assert!(
        migrated
            .table_exists(Some("main"), "chat_kept_hooks")
            .unwrap()
    );
}
