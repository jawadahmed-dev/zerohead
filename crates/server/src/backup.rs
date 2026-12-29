//! One installation, one copy at a time. A job belongs to the server, not the socket that
//! started it. Shutdown drains the writer before giving server.lock back.

use std::path::PathBuf;
use std::sync::{
    Arc, Mutex,
    atomic::{AtomicBool, Ordering},
};
use std::time::Duration;

use serde::Deserialize;
use serde_json::Value;
use tokio::sync::{OwnedMutexGuard, RwLock, watch};
use zerohead_backup::{self as backup, Error, ExportHold, Progress, SecretString};
use zerohead_core::{
    BackupPhase as Phase, BackupStatus, InstallEvent, RestoreHereParams, RpcError,
};

use crate::{
    AppState,
    rpc::{self, Failure, Outcome},
};

pub(crate) struct Jobs {
    status: Mutex<BackupStatus>,
    running: Arc<tokio::sync::Mutex<()>>,
    pub access: RwLock<()>,
    pub stop_operators: watch::Sender<()>,
    cancel: AtomicBool,
}

impl Default for Jobs {
    fn default() -> Self {
        Self {
            status: Default::default(),
            running: Default::default(),
            access: Default::default(),
            stop_operators: watch::channel(()).0,
            cancel: AtomicBool::new(false),
        }
    }
}

impl Jobs {
    fn begin(&self) -> Outcome<OwnedMutexGuard<()>> {
        let guard = self
            .running
            .clone()
            .try_lock_owned()
            .map_err(|_| RpcError::conflict("A copy is already in progress."))?;
        self.cancel.store(false, Ordering::Release);
        Ok(guard)
    }

    pub async fn shutdown(&self) {
        self.cancel.store(true, Ordering::Release);
        let _job = self.running.lock().await;
    }

    fn status(&self) -> BackupStatus {
        self.status
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }

    fn update(&self, state: &AppState, status: BackupStatus) {
        let mut previous = self.status.lock().unwrap_or_else(|e| e.into_inner());
        let announce = previous.phase != status.phase
            // The files are counted, and now they are written.
            || (previous.total_bytes == 0) != (status.total_bytes == 0)
            || previous.bytes / (4 << 20) != status.bytes / (4 << 20);
        *previous = status.clone();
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
        self.update(state, status.clone());
        status
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Options {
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
        "backup.status" => rpc::result(jobs.status()),
        "backup.cancel" => {
            jobs.cancel.store(true, Ordering::Release);
            rpc::result(jobs.status())
        }
        "restore.checklist" => rpc::result(backup::checklist(&state.store).map_err(failure)?),
        "restore.start_here" => {
            let _guard = jobs.begin()?;
            let RestoreHereParams { confirmed } = rpc::params(raw)?;
            let checklist = backup::start_here(&state.store, confirmed).map_err(failure)?;
            state.engine.look_again();
            let _ = state.install_events.send(InstallEvent::AccountChanged {});
            rpc::result(checklist)
        }
        "backup.plan" | "restore.check" => {
            let guard = jobs.begin()?;
            let check = (method == "restore.check")
                .then(|| options(raw))
                .transpose()?;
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
            let (options, password) = options(raw)?;
            let restoring = method == "restore.start";
            let guard = jobs.begin()?;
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
