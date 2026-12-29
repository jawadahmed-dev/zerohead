//! The lock, rather than a health check or a stale access file, decides who owns the data.

use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};
use std::time::Duration;

use crate::owner::safe;
use anyhow::{Result, bail};
use serde_json::json;
use zerohead_backup::{self as backup, ExposeSecret, Progress, SecretString};
use zerohead_client::RpcClient;
use zerohead_core::{BackupPhase, BackupStatus, HoldReason, RestoreCheck, RestoreChecklist};
use zerohead_store::Store;

fn read_password(file: Option<PathBuf>, saving: bool) -> Result<SecretString> {
    if let Some(path) = file {
        let mut contents = String::new();
        File::open(path)?.take(4099).read_to_string(&mut contents)?;
        if contents.ends_with('\n') {
            contents.pop();
            if contents.ends_with('\r') {
                contents.pop();
            }
        }
        return Ok(backup::password(contents)?);
    }
    if saving {
        eprintln!(
            "We cannot open this file without the password. If you forget it, the file is lost."
        );
    }
    let password = backup::password(rpassword::prompt_password("Password: ")?)?;
    if saving && password.expose_secret() != rpassword::prompt_password("Type it again: ")? {
        bail!("The passwords do not match.");
    }
    Ok(password)
}

pub fn run(
    home: &Path,
    file: PathBuf,
    stop: Option<bool>,
    password_file: Option<PathBuf>,
    yes: bool,
) -> Result<()> {
    if std::env::var_os("ZEROHEAD_AGENT_SESSION").is_some() {
        bail!("Only the owner can save or restore a copy.");
    }
    if stop.is_some() && !home.join("instance.sqlite").is_file() {
        bail!(backup::Error::Empty);
    }
    let file = std::path::absolute(file)?;
    let password = read_password(password_file, stop.is_some())?;
    fs::create_dir_all(home)?;
    let lock = File::options()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(home.join("server.lock"))?;
    let rt = tokio::runtime::Runtime::new()?;
    match lock.try_lock() {
        Ok(()) => {
            let cancelled = Arc::new(AtomicBool::new(false));
            let flag = cancelled.clone();
            rt.spawn(async move {
                if tokio::signal::ctrl_c().await.is_ok() {
                    flag.store(true, Ordering::Release);
                }
            });
            let last = std::cell::Cell::new(None);
            let progress = Progress {
                cancelled: &cancelled,
                report: &|status| {
                    let counted = status.total_bytes > 0;
                    let now = (status.phase, counted, status.bytes / (16 << 20));
                    if last.replace(Some(now)) != Some(now) {
                        show(&status);
                    }
                },
            };
            if backup::pending(home) {
                bail!("Restart zerohead to finish restoring your data.");
            }
            backup::sweep(home)?;
            if stop.is_some() {
                let info = backup::export_offline(home, &file, &password, &progress)?;
                describe(&info);
                println!("Your file is saved and checked.");
            } else {
                let store = Store::open(home)?;
                store.release_hold(HoldReason::Export)?;
                let info = backup::preview(&store, &file, &password, &progress)?;
                confirm_restore(&info, yes)?;
                backup::prepare_replacing(
                    &store,
                    &file,
                    &password,
                    &progress,
                    !info.replaces.is_empty(),
                )?;
                drop(store);
                backup::apply_pending(home)?;
                let restored = Store::open(home)?;
                let checklist = backup::checklist(&restored)?;
                if !checklist.held {
                    bail!("Could not verify the hold on restored agents.");
                }
                backup::completed_start(home)?;
                println!(
                    "Your data is restored. Your agents are on hold. Review it with zerohead restore --start-here."
                );
            }
            Ok(())
        }
        Err(std::fs::TryLockError::WouldBlock) => {
            rt.block_on(online(home, &file, stop, password, yes))
        }
        Err(std::fs::TryLockError::Error(e)) => Err(e.into()),
    }
}

fn show(status: &BackupStatus) {
    if status.total_bytes == 0 {
        eprintln!("{}", safe(&status.message));
    } else {
        eprintln!(
            "{} {} of {} bytes",
            safe(&status.message),
            status.bytes,
            status.total_bytes
        );
    }
}

fn describe(info: &RestoreCheck) {
    println!(
        "{} companies from {} on {} (zerohead {})",
        info.companies.len(),
        safe(&info.computer),
        safe(&info.date),
        safe(&info.version)
    );
    for name in &info.companies {
        println!("Company: {}", safe(name));
    }
    for item in &info.excluded {
        println!("Left out: {}", safe(item));
    }
    for folder in &info.folders_outside {
        println!(
            "Project {}: copy {} separately",
            safe(&folder.project),
            safe(&folder.path)
        );
    }
    for path in &info.linked_skills {
        println!("Link skills again: {}", safe(path));
    }
    for item in &info.renamed {
        println!(
            "Renamed {} to {}",
            safe(&item.original),
            safe(&item.saved_as)
        );
    }
    for task in &info.uncommitted {
        for name in [&task.patch, &task.bundle].into_iter().flatten() {
            println!(
                "{} / {}: {}",
                safe(&task.project),
                safe(&task.title),
                safe(name)
            );
        }
    }
    for part in &info.replaces {
        println!(
            "Will replace {} ({} bytes). The old copy stays in a before-restore folder.",
            safe(&part.name),
            part.bytes
        );
    }
}

fn ask(words: &str) -> Result<()> {
    eprintln!("{words} Type yes to continue.");
    let mut line = String::new();
    std::io::stdin().read_line(&mut line)?;
    if !line.trim().eq_ignore_ascii_case("yes") {
        bail!("Cancelled.");
    }
    Ok(())
}

fn confirm_restore(info: &RestoreCheck, yes: bool) -> Result<()> {
    describe(info);
    if !yes {
        ask("Restore these companies on this computer? Your agents will stay on hold.")?;
    }
    Ok(())
}

fn confirm_start(list: &RestoreChecklist) -> Result<()> {
    if !list.held {
        bail!("There is no restored work waiting to start.");
    }
    for (label, items) in [
        ("Program", &list.programs),
        ("Address", &list.addresses),
        ("Environment name", &list.environment_names),
        ("Routine", &list.routines),
        ("Pair again", &list.chat_bridges),
        ("Connect", &list.ai_tools),
        ("Sign in", &list.apps),
        ("Link skills", &list.linked_skills),
    ] {
        for item in items {
            println!("{label}: {}", safe(item));
        }
    }
    for part in &list.previous {
        println!("Previous data: {} ({} bytes)", safe(&part.name), part.bytes);
    }
    println!("Waiting tasks: {}", list.waiting_tasks);
    ask(&format!(
        "Is zerohead stopped on {}? Otherwise the same work may run twice.",
        safe(&list.computer)
    ))?;
    ask(
        "Each computer counts its budget separately, so you could pay twice. Start waiting work and routines here now?",
    )
}

pub fn start_here(home: &Path) -> Result<()> {
    if std::env::var_os("ZEROHEAD_AGENT_SESSION").is_some() {
        bail!("Only the owner can start restored work.");
    }
    let lock = File::options()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(home.join("server.lock"))?;
    match lock.try_lock() {
        Ok(()) => {
            let store = Store::open(home)?;
            confirm_start(&backup::checklist(&store)?)?;
            backup::start_here(&store, true)?;
            if !store.agent_holds()?.is_empty() { bail!("Your agents are still on hold. Check the account and devices before starting work."); }
        }
        Err(std::fs::TryLockError::WouldBlock) => {
            tokio::runtime::Runtime::new()?.block_on(async {
                let client = local(home).await?;
                let list: RestoreChecklist = client.call("restore.checklist", &json!({})).await?;
                confirm_start(&list)?;
                let _: RestoreChecklist = client
                    .call("restore.start_here", &json!({"confirmed":true}))
                    .await?;
                let remaining:zerohead_core::AgentsHoldStatus=client.call("agents.hold_status",&json!({})).await?;
                if !remaining.holds.is_empty(){bail!("Your agents are still on hold. Check the account and devices before starting work.");}
                Ok::<(), anyhow::Error>(())
            })?
        }
        Err(std::fs::TryLockError::Error(e)) => return Err(e.into()),
    }
    println!("Restored work is allowed to start here.");
    Ok(())
}

async fn local(home: &Path) -> Result<RpcClient> {
    let (client, _, mut events, _) = RpcClient::connect_here(home).await?;
    tokio::spawn(async move { while events.recv().await.is_some() {} });
    Ok(client)
}

async fn online(
    home: &Path,
    file: &Path,
    stop: Option<bool>,
    password: SecretString,
    yes: bool,
) -> Result<()> {
    let (client, _, mut events, _) = RpcClient::connect_here(home).await?;
    let mut params = json!({"path":file,"password":password.expose_secret()});
    let method = if let Some(stop) = stop {
        params["stop_runs"] = stop.into();
        "backup.start"
    } else {
        let info: RestoreCheck = client
            .call_within("restore.check", &params, Duration::from_secs(3600))
            .await?;
        confirm_restore(&info, yes)?;
        params["replace"] = (!info.replaces.is_empty()).into();
        "restore.start"
    };
    // Every question and Ctrl+C is about this copy, and never about another one that goes on.
    let id = zerohead_core::DeviceId::new().to_string();
    params["id"] = id.as_str().into();
    let mut status: BackupStatus = client.call(method, &params).await?;
    drop(params);
    drop(password);
    loop {
        show(&status);
        if let Some(info) = &status.report {
            describe(info);
        }
        match status.phase {
            BackupPhase::Done | BackupPhase::RestartNeeded => return Ok(()),
            BackupPhase::Failed | BackupPhase::Cancelled | BackupPhase::Idle => {
                bail!("The copy did not finish.")
            }
            _ => (),
        }
        let method = tokio::select! {
            event=events.recv()=>match event {
                Some(zerohead_client::ServerMessage::InstallEvent(frame))=>{
                    // A restore.check response can be followed by its queued checking/idle
                    // events. Only the terminal event for the requested job supersedes polling.
                    if let zerohead_core::InstallEvent::BackupChanged{status:next}=frame.event
                        && next.id==id && next.phase==BackupPhase::RestartNeeded && stop.is_none() {
                        status=next;
                    }
                    continue;
                }
                Some(zerohead_client::ServerMessage::Event(_))=>continue,
                _ if stop.is_none() && (backup::pending(home)||backup::installed(home)||home.join(Store::RESTORE_HOLD).is_file())=>{
                    println!("zerohead is restarting. Check the restored data before starting your agents.");
                    return Ok(());
                }
                _=>bail!("The connection ended. Check the copy in zerohead."),
            },
            _ = tokio::signal::ctrl_c() => "backup.cancel",
            () = tokio::time::sleep(Duration::from_millis(500)) => "backup.status",
        };
        match client.call(method, &json!({"id":id})).await {
            Ok(next) => status = next,
            Err(
                zerohead_client::ClientError::ConnectionClosed
                | zerohead_client::ClientError::Closed { .. },
            ) if stop.is_none() => continue,
            Err(error) => return Err(error.into()),
        }
    }
}
