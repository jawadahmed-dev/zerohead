//! One installation, one copy at a time. A job belongs to the server, not the socket that
//! started it. Shutdown drains the writer before giving server.lock back.

use std::collections::VecDeque;
use std::path::PathBuf;
use std::sync::{
    Arc, Mutex, MutexGuard,
    atomic::{AtomicBool, Ordering},
};
use std::time::Duration;

use serde::Deserialize;
use serde_json::Value;
use tokio::sync::{OwnedMutexGuard, RwLock, watch};
use zerohead_backup::{self as backup, Error, ExportHold, Progress, SecretString};
use zerohead_core::{
    BackupCancelParams, BackupJobParams, BackupKind as Kind, BackupPhase as Phase, BackupStatus,
    DeviceId, InstallEvent, RestoreHereParams, RpcError,
};

use crate::{
    AppState,
    rpc::{self, Failure, Outcome},
};

/// The job that goes on or was the last one, and how saves and restores ended.
#[derive(Default)]
struct Known {
    id: String,
    kind: Kind,
    /// What was said last. It is still about the job before while a new one has said nothing yet.
    status: BackupStatus,
    /// An app that asks late still hears about its own one, whatever came after it.
    ended: VecDeque<BackupStatus>,
}

const REMEMBERED: usize = 16;

pub(crate) struct Jobs {
    known: Mutex<Known>,
    running: Arc<tokio::sync::Mutex<()>>,
    pub access: RwLock<()>,
    pub stop_operators: watch::Sender<()>,
    cancel: AtomicBool,
}

impl Default for Jobs {
    fn default() -> Self {
        Self {
            known: Default::default(),
            running: Default::default(),
            access: Default::default(),
            stop_operators: watch::channel(()).0,
            cancel: AtomicBool::new(false),
        }
    }
}

impl Jobs {
    fn known(&self) -> MutexGuard<'_, Known> {
        self.known.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn begin(&self, id: Option<String>, kind: Kind) -> Outcome<OwnedMutexGuard<()>> {
        let id = id.unwrap_or_else(|| DeviceId::new().to_string());
        if id.is_empty() || id.len() > 64 {
            return Err(RpcError::invalid("id has 1 to 64 characters").into());
        }
        let guard = self
            .running
            .clone()
            .try_lock_owned()
            .map_err(|_| RpcError::conflict("A copy is already in progress."))?;
        let mut known = self.known();
        (known.id, known.kind) = (id, kind);
        self.cancel.store(false, Ordering::Release);
        Ok(guard)
    }

    pub async fn shutdown(&self) {
        self.cancel.store(true, Ordering::Release);
        let _job = self.running.lock().await;
    }

    /// Stops the job with this ID. Another one that goes on by now is somebody else's.
    fn stop(&self, id: &str) {
        let known = self.known();
        if known.id == id {
            self.cancel.store(true, Ordering::Release);
        }
    }

    /// The last job, or the one with `id`. One that nobody knows has no ID: this server was started
    /// again since, or it never began.
    fn status(&self, id: Option<&str>) -> BackupStatus {
        let known = self.known();
        match id {
            Some(id) if known.status.id != id => {
                let ended = known.ended.iter().find(|status| status.id == id);
                ended.cloned().unwrap_or_default()
            }
            _ => known.status.clone(),
        }
    }

    fn update(&self, state: &AppState, mut status: BackupStatus) {
        let mut known = self.known();
        status.id.clone_from(&known.id);
        status.kind = known.kind;
        let previous = &known.status;
        let announce = previous.id != status.id
            || previous.phase != status.phase
            // The files are counted, and now they are written.
            || (previous.total_bytes == 0) != (status.total_bytes == 0)
            || previous.bytes / (4 << 20) != status.bytes / (4 << 20);
        known.status = status.clone();
        if matches!(status.kind, Kind::Save | Kind::Restore)
            && matches!(status.phase, Phase::Done | Phase::Cancelled | Phase::Failed)
        {
            known.ended.truncate(REMEMBERED - 1);
            known.ended.push_front(status.clone());
        }
        if announce {
            let _ = state
                .install_events
                .send(InstallEvent::BackupChanged { status });
        }
    }

    fn phase(&self, state: &AppState, phase: Phase, message: &str) -> BackupStatus {
        let status = BackupStatus {
            phase,
            message: message.into(),
            ..Default::default()
        };
        self.update(state, status);
        self.status(None)
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Options {
    #[serde(default)]
    id: Option<String>,
    path: PathBuf,
    #[serde(default)]
    stop_runs: bool,
    #[serde(default)]
    replace: bool,
}

fn options(mut raw: Value) -> Outcome<(Options, SecretString)> {
    let Some(Value::String(value)) = raw.as_object_mut().and_then(|o| o.remove("password")) else {
        return Err(RpcError::invalid("Enter the password for this file.").into());
    };
    let password = backup::password(value).map_err(failure)?;
    let options: Options = serde_json::from_value(raw)
        .map_err(|_| RpcError::invalid("Choose a file on this computer."))?;
    if !options.path.is_absolute() {
        return Err(RpcError::invalid("Choose a file on this computer.").into());
    }
    Ok((options, password))
}

fn failure(error: Error) -> Failure {
    RpcError::conflict(error.to_string()).into()
}

pub(crate) async fn dispatch(state: &AppState, method: &str, raw: Value) -> Outcome<Value> {
    let jobs = &state.backup;
    match method {
        "backup.suggest_password" => rpc::result(zerohead_core::SuggestedPassword {
            password: backup::suggest_password().map_err(failure)?,
        }),
        "backup.status" => {
            let BackupJobParams { id } = rpc::params(raw)?;
            rpc::result(jobs.status(id.as_deref()))
        }
        "backup.cancel" => {
            let BackupCancelParams { id } = rpc::params(raw)?;
            jobs.stop(&id);
            rpc::result(jobs.status(Some(&id)))
        }
        "restore.checklist" => rpc::result(backup::checklist(&state.store).map_err(failure)?),
        "restore.start_here" => {
            let _guard = jobs.begin(None, Kind::None)?;
            let RestoreHereParams { confirmed } = rpc::params(raw)?;
            let checklist = backup::start_here(&state.store, confirmed).map_err(failure)?;
            state.engine.look_again();
            let _ = state.install_events.send(InstallEvent::AccountChanged {});
            rpc::result(checklist)
        }
        "backup.plan" | "restore.check" => {
            let (id, check) = if method == "restore.check" {
                let (mut options, password) = options(raw)?;
                (options.id.take(), Some((options, password)))
            } else {
                (rpc::params::<BackupJobParams>(raw)?.id, None)
            };
            let guard = jobs.begin(id, Kind::Look)?;
            let state = state.clone();
            tokio::task::spawn_blocking(move || {
                let _guard = guard;
                let jobs = &state.backup;
                let progress = Progress {
                    cancelled: &jobs.cancel,
                    report: &|status| jobs.update(&state, status),
                };
                let result = if let Some((options, password)) = check {
                    backup::preview(&state.store, &options.path, &password, &progress)
                        .map_err(failure)
                        .and_then(rpc::result)
                } else {
                    backup::plan(&state.store, &progress)
                        .map_err(failure)
                        .and_then(rpc::result)
                };
                jobs.phase(&state, Phase::Idle, "");
                result
            })
            .await
            .map_err(|_| RpcError::internal("Could not check this copy."))?
        }
        "backup.start" | "restore.start" => {
            let (mut options, password) = options(raw)?;
            let restoring = method == "restore.start";
            let kind = if restoring { Kind::Restore } else { Kind::Save };
            let guard = jobs.begin(options.id.take(), kind)?;
            if backup::pending(state.store.root()) {
                return Err(failure(Error::Pending));
            }
            if restoring && !state.store.can_restore()? {
                return Err(failure(Error::Companies));
            }
            if !restoring && state.store.list_companies()?.is_empty() {
                return Err(failure(Error::Empty));
            }
            let update = state.updates.reserve_copy()?;
            let hold = (!restoring)
                .then(|| ExportHold::take(state.store.clone()))
                .transpose()
                .map_err(failure)?;
            let start = if restoring {
                jobs.phase(state, Phase::Restoring, "Setting up your data…")
            } else {
                jobs.phase(
                    state,
                    Phase::WaitingForRuns,
                    "Waiting for running work to finish…",
                )
            };
            let state = state.clone();
            tokio::spawn(async move {
                let (_guard, _update) = (guard, update);
                let result = run(&state, options, password, hold).await;
                let jobs = &state.backup;
                match result {
                    Ok(_) if restoring => {
                        jobs.phase(&state,Phase::RestartNeeded,"Restart zerohead to finish restoring your data. Your agents will be on hold.");
                        let updates = state.updates.clone();
                        let _ =
                            tokio::task::spawn_blocking(move || updates.restart_after_restore())
                                .await;
                    }
                    Ok(report) => {
                        jobs.update(
                            &state,
                            BackupStatus {
                                phase: Phase::Done,
                                message: format!(
                                    "Saved and checked {} companies.",
                                    report.companies.len()
                                ),
                                report: Some(Box::new(report)),
                                ..Default::default()
                            },
                        );
                    }
                    Err(Error::Cancelled) => {
                        jobs.phase(&state, Phase::Cancelled, "Cancelled.");
                    }
                    Err(error) => {
                        jobs.phase(&state, Phase::Failed, &error.to_string());
                    }
                }
            });
            rpc::result(start)
        }
        _ => Err(RpcError::invalid("Unknown method.").into()),
    }
}

async fn run(
    state: &AppState,
    options: Options,
    password: SecretString,
    hold: Option<ExportHold>,
) -> backup::Result<zerohead_core::RestoreCheck> {
    let gate = state.engine.hold_for_update().await;
    let jobs = &state.backup;
    if hold.is_some() && options.stop_runs {
        state.engine.stop_runs().await;
        jobs.stop_operators.send_replace(());
    }
    while gate.runs_going() > 0 {
        if jobs.cancel.load(Ordering::Acquire) {
            return Err(Error::Cancelled);
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    let _quiet = jobs.access.write().await;
    let state = state.clone();
    tokio::task::spawn_blocking(move || {
        let jobs = &state.backup;
        let progress = Progress {
            cancelled: &jobs.cancel,
            report: &|status| jobs.update(&state, status),
        };
        match hold {
            Some(hold) => backup::export(&hold, &options.path, &password, &progress),
            None => backup::prepare_replacing(
                &state.store,
                &options.path,
                &password,
                &progress,
                options.replace,
            ),
        }
    })
    .await
    .map_err(|_| Error::Damaged)?
}
