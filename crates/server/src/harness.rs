//! Agent harnesses on this computer: what is installed, what the owner connected, and the vendor's
//! installer (`harness.*`). Both the server's protocol and the `zerohead harness` command use
//! [`Harnesses`], so they say and do the same.
//!
//! Nothing here starts a model run. A check runs `--version` and a sign-in status command; an
//! install runs the vendor's own installer, only when the owner asked for it.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, PoisonError};

use tokio::sync::{broadcast, mpsc};
use tokio_util::sync::CancellationToken;
use zerohead_core::harness::ModelSource;
use zerohead_core::rpc::HarnessWaiting;
use zerohead_core::{
    AcpTool, AdapterKind, CompanyId, Event, HarnessCheck, HarnessConnection, HarnessDetails,
    HarnessInfo, HarnessInstall, HarnessInstallRun, HarnessModels, HarnessModelsParams,
    HarnessModelsResult, HarnessSignIn, HarnessSignInState, HarnessState, InstallState, RpcError,
    SignIn, enum_str, now_ms,
};
use zerohead_core::{
    HarnessCommandEntry, HarnessCommandSource, HarnessCommands, HarnessCommandsParams,
    HarnessCommandsResult, InstallEvent,
};
use zerohead_runner::commands::{self, CommandDirs};
use zerohead_runner::harness::sign_in::{self, Said, SignInFailure, SignInMeans};
use zerohead_runner::harness::{self, InstallPlan};
use zerohead_store::{CachedModelCatalog, Store};
use zeroize::Zeroizing;

/// What differs between a real install and a test: where "home" is, and what installs.
#[derive(Clone, Default)]
pub struct HarnessOptions {
    /// The home folder to look in and to put settings under. `None`: the user's own.
    pub home: Option<PathBuf>,
    /// Look for programs only in these folders instead of on `PATH`. Tests set it (empty) so
    /// the real programs on the owner's `PATH` are not seen.
    pub search: Option<Vec<PathBuf>>,
    /// Installers that replace the vendors', by harness. Tests use stand-ins; nothing sets this
    /// in a real install.
    pub installs: Vec<(AdapterKind, InstallPlan)>,
}

/// A sign-in that is going, or how the last one failed.
struct SigningIn {
    shown: HarnessSignIn,
    code: mpsc::Sender<Zeroizing<String>>,
    /// Ends the tool's program. It also says which sign-in this is.
    stop: CancellationToken,
}

pub struct Harnesses {
    store: Arc<Store>,
    options: HarnessOptions,
    command_update: Mutex<()>,
    checks: Mutex<HashMap<AdapterKind, HarnessCheck>>,
    installs: Mutex<HashMap<AdapterKind, HarnessInstallRun>>,
    sign_ins: Mutex<HashMap<AdapterKind, SigningIn>>,
    /// Coalesced in-flight model discovery probes, keyed by harness.
    model_refreshes: Mutex<HashMap<AdapterKind, Arc<tokio::sync::Notify>>>,
    /// How many [`InstallHold`]s exist: an update holds installs as it holds runs.
    held: AtomicUsize,
}

/// While this exists no agent tool install starts (`plan/10` §5). Dropping it lifts the hold.
pub struct InstallHold(Arc<Harnesses>);

impl Drop for InstallHold {
    fn drop(&mut self) {
        self.0.held.fetch_sub(1, Ordering::AcqRel);
    }
}

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

type Outcome<T> = Result<T, RpcError>;

fn internal(error: impl std::fmt::Display) -> RpcError {
    tracing::error!(%error, "harness request failed");
    RpcError::internal("internal error")
}

impl Harnesses {
    pub fn new(store: Arc<Store>, options: HarnessOptions) -> Self {
        Self {
            store,
            options,
            command_update: Mutex::default(),
            checks: Mutex::default(),
            installs: Mutex::default(),
            sign_ins: Mutex::default(),
            model_refreshes: Mutex::default(),
            held: AtomicUsize::new(0),
        }
    }

    /// True while an update hold is active (used to skip background model refreshes).
    pub fn is_held(&self) -> bool {
        self.held.load(Ordering::Acquire) > 0
    }

    /// Refuses every install from now on, until the hold is dropped. An install that was
    /// recorded before this returns is counted by [`installs_running`](Self::installs_running):
    /// `start_install` checks the hold and records the install under one lock, the same lock the
    /// count is read under, so no install can start after a count that read zero.
    pub fn hold_installs(self: &Arc<Self>) -> InstallHold {
        self.held.fetch_add(1, Ordering::AcqRel);
        InstallHold(self.clone())
    }

    fn home(&self) -> Option<PathBuf> {
        self.options.home.clone().or_else(std::env::home_dir)
    }

    fn plan(&self, kind: AdapterKind) -> Option<InstallPlan> {
        self.options
            .installs
            .iter()
            .find(|(named, _)| *named == kind)
            .map(|(_, plan)| plan.clone())
            .or_else(|| harness::install_plan(kind))
    }

    fn spec(kind: AdapterKind) -> Outcome<&'static harness::Spec> {
        harness::spec(kind).ok_or_else(|| {
            RpcError::invalid(
                "A program or a web service is no agent tool. Agent tools are listed under Agent tools.",
            )
        })
    }

    /// Every harness, in the order the app shows them.
    pub fn list(&self) -> Outcome<Vec<HarnessInfo>> {
        harness::HARNESSES
            .into_iter()
            .map(|kind| self.info(kind))
            .collect()
    }

    /// One harness as the owner sees it now. Reads the database and looks for files; it runs
    /// nothing.
    pub fn info(&self, kind: AdapterKind) -> Outcome<HarnessInfo> {
        let spec = Self::spec(kind)?;
        let connection = self.store.harness_connection(kind).map_err(internal)?;
        let details = self.store.harness_details(kind).map_err(internal)?;
        let check = lock(&self.checks).get(&kind).cloned();
        let abilities = check
            .as_ref()
            .and_then(|check| check.abilities.clone())
            .or(details.abilities);
        let home = self.home();
        let (state, path, missing) = match &connection {
            Some(connection) => (
                HarnessState::Connected,
                Some(connection.path.clone()),
                !Path::new(&connection.path).exists(),
            ),
            None => match self.found(kind, home.as_deref())? {
                Some(found) => (
                    HarnessState::NotConnected,
                    Some(found.to_string_lossy().into_owned()),
                    false,
                ),
                None => (HarnessState::NotInstalled, None, false),
            },
        };
        let plan = self.plan(kind);
        Ok(HarnessInfo {
            harness: kind,
            label: details.name.unwrap_or_else(|| spec.label.to_owned()),
            program: spec.program.to_owned(),
            state,
            path,
            version: connection
                .as_ref()
                .map(|connection| connection.version.clone())
                .or_else(|| check.as_ref().and_then(|check| check.version.clone())),
            connected_at: connection
                .as_ref()
                .map(|connection| connection.connected_at),
            settings_file: connection.and_then(|connection| connection.settings_file),
            check,
            missing,
            can_sign_in: sign_in::means(kind).is_some(),
            signing_in: lock(&self.sign_ins).get(&kind).map(|one| one.shown.clone()),
            install: HarnessInstall {
                supported: plan.is_some(),
                command: plan.map_or_else(|| spec.install.to_owned(), |plan| plan.shown),
                vendor_url: spec.vendor_url.to_owned(),
                run: lock(&self.installs).get(&kind).cloned(),
            },
            notes: harness::notes(kind)
                .iter()
                .map(|note| (*note).to_owned())
                .collect(),
            abilities,
        })
    }

    /// The program of a harness that is not connected, if it is on this computer: found on
    /// `PATH` or where the vendor's installer puts it, else the one the owner connected last
    /// (typed by its path) when it is still there.
    fn found(&self, kind: AdapterKind, home: Option<&Path>) -> Outcome<Option<PathBuf>> {
        if let Ok(Some(found)) = harness::locate(kind, None, home, self.options.search.as_deref()) {
            return Ok(Some(found));
        }
        Ok(self
            .store
            .remembered_harness_path(kind)
            .map_err(internal)?
            .map(PathBuf::from)
            .filter(|path| path.is_file()))
    }

    /// The program to look at: the one named, the connected one, or the one found.
    fn program(&self, kind: AdapterKind, named: Option<&str>) -> Outcome<PathBuf> {
        let spec = Self::spec(kind)?;
        let connected = self.store.harness_connection(kind).map_err(internal)?;
        let named = named.or(connected
            .as_ref()
            .map(|connection| connection.path.as_str()));
        if named.is_none()
            && connected.is_none()
            && let Some(found) = self.found(kind, self.home().as_deref())?
        {
            return Ok(found);
        }
        match harness::locate(
            kind,
            named,
            self.home().as_deref(),
            self.options.search.as_deref(),
        )
        .map_err(RpcError::invalid)?
        {
            Some(path) => Ok(path),
            None if spec.program.is_empty() => Err(RpcError::invalid(
                "Say where the program is: give its full path.",
            )),
            None => Err(RpcError::invalid(format!(
                "{} was not found on this computer (looked for `{}`). Install it first, or give \
                 the full path of the program.",
                spec.label, spec.program
            ))),
        }
    }

    /// Runs `--version` and the sign-in status command, and remembers what they said. Changes
    /// nothing else.
    pub async fn check(&self, kind: AdapterKind, named: Option<&str>) -> Outcome<HarnessInfo> {
        self.check_with(kind, named, None).await
    }

    /// The same, with what stands behind the path of a program zerohead does not know.
    pub async fn check_with(
        &self,
        kind: AdapterKind,
        named: Option<&str>,
        args: Option<Vec<String>>,
    ) -> Outcome<HarnessInfo> {
        let program = self.program(kind, named)?;
        let args = self.args(kind, args)?;
        self.look(kind, &program, &args).await;
        self.info(kind)
    }

    /// Asks the program what it is, and remembers the answer.
    async fn look(&self, kind: AdapterKind, program: &Path, args: &[String]) -> harness::Checked {
        let found = harness::check(kind, program, args, self.options.home.as_deref()).await;
        lock(&self.checks).insert(kind, found.check.clone());
        found
    }

    /// What stands behind the program: the words the owner gave now, or the ones he gave before.
    /// Only a program zerohead does not know has any.
    fn args(&self, kind: AdapterKind, given: Option<Vec<String>>) -> Outcome<Vec<String>> {
        let given = match given {
            Some(given) => given,
            None => return Ok(self.store.harness_details(kind).map_err(internal)?.args),
        };
        if given.is_empty() {
            return Ok(given);
        }
        if kind != AdapterKind::Acp(AcpTool::Other) {
            return Err(RpcError::invalid(
                "zerohead knows how to start this tool. Leave out what stands behind the path.",
            ));
        }
        let fits = |word: &String| {
            !word.trim().is_empty() && word.len() <= 1000 && !word.chars().any(char::is_control)
        };
        if given.len() > 32 || !given.iter().all(fits) {
            return Err(RpcError::invalid(
                "What stands behind the path is too long, or has a line break in it.",
            ));
        }
        Ok(given)
    }

    /// Connects a harness: checks that the program runs, adds zerohead to the harness's own
    /// settings where it has such a file, and records the connection. Nothing is recorded when a
    /// step fails.
    pub async fn connect(&self, kind: AdapterKind, named: Option<&str>) -> Outcome<HarnessInfo> {
        self.connect_with(kind, named, None).await
    }

    pub async fn connect_with(
        &self,
        kind: AdapterKind,
        named: Option<&str>,
        args: Option<Vec<String>>,
    ) -> Outcome<HarnessInfo> {
        let spec = Self::spec(kind)?;
        if self.installing(kind) {
            return Err(RpcError::conflict(format!(
                "{} is being installed. Connect it when the install is done.",
                spec.label
            )));
        }
        let program = self.program(kind, named)?;
        let args = self.args(kind, args)?;
        let harness::Checked { check: found, name } = self.look(kind, &program, &args).await;
        let Some(version) = found.version else {
            let why = found.problem.unwrap_or_else(|| "it did not run".to_owned());
            return Err(RpcError::invalid(format!(
                "{} did not run, so it was not connected: {why}.",
                spec.label
            )));
        };
        let mut settings_file = None;
        if harness::has_settings_entry(kind) {
            let home = self.home().ok_or_else(|| {
                RpcError::invalid(format!(
                    "zerohead could not find the home folder, so it cannot add its entry to {}'s settings.",
                    spec.label
                ))
            })?;
            settings_file = harness::add_settings_entry(kind, &home)
                .map_err(RpcError::invalid)?
                .map(|file| file.to_string_lossy().into_owned());
        }
        self.store
            .set_harness_connection(&HarnessConnection {
                harness: kind,
                path: program.to_string_lossy().into_owned(),
                version,
                connected_at: now_ms(),
                settings_file,
            })
            .map_err(internal)?;
        self.store
            .remember_harness_path(kind, &program.to_string_lossy())
            .map_err(internal)?;
        if matches!(kind, AdapterKind::Acp(_)) {
            self.store
                .set_harness_details(
                    kind,
                    &HarnessDetails {
                        args,
                        // The makers' own names are known for all the others.
                        name: name.filter(|_| kind == AdapterKind::Acp(AcpTool::Other)),
                        abilities: found.abilities,
                    },
                )
                .map_err(internal)?;
        }
        // Wake-ups that waited more than a week for this connection are not run now; newer ones
        // run as they would have.
        if let Err(error) = self.drop_stale_wakeups(kind, now_ms()) {
            tracing::error!(%error.message, "could not drop old wake-ups after a connect");
        }
        self.info(kind)
    }

    /// Reads the cached model catalog for `kind`, or returns the built-in curated fallback
    /// catalog when nothing has been cached yet. Never runs a CLI probe.
    pub fn cached_models(&self, kind: AdapterKind) -> Outcome<HarnessModels> {
        Self::spec(kind)?;
        let key = enum_str(&kind);
        match self.store.model_catalog(&key).map_err(internal)? {
            Some(row) => Ok(HarnessModels {
                harness: kind,
                source: row.source,
                account_note: row.account_note,
                fetched_at: Some(row.fetched_at),
                models: row.models,
                problem: row.problem,
            }),
            None => Ok(zerohead_runner::models::fallback_catalog(kind)),
        }
    }

    /// Serves `harness.models`. Without `refresh: true`, reads instantly from SQLite/fallback.
    /// With `refresh: true`, runs coalesced discovery for connected target harness(es).
    pub async fn models(
        &self,
        params: HarnessModelsParams,
        engine: Option<&zerohead_engine::Engine>,
    ) -> Outcome<HarnessModelsResult> {
        let targets: Vec<AdapterKind> = match params.harness {
            Some(kind) => {
                Self::spec(kind)?;
                vec![kind]
            }
            None => harness::HARNESSES.to_vec(),
        };
        let refresh = params.refresh.unwrap_or(false);
        let mut catalogs = Vec::with_capacity(targets.len());
        for kind in targets {
            let catalog = if refresh {
                self.refresh_models(kind, engine).await?
            } else {
                self.cached_models(kind)?
            };
            catalogs.push(catalog);
        }
        Ok(HarnessModelsResult { catalogs })
    }

    /// Runs zero-token model discovery for a connected harness, coalescing concurrent refreshes
    /// for the same harness. On failure, preserves the last `discovered` models while recording
    /// `problem`.
    pub async fn refresh_models(
        &self,
        kind: AdapterKind,
        engine: Option<&zerohead_engine::Engine>,
    ) -> Outcome<HarnessModels> {
        Self::spec(kind)?;
        let Some(conn) = self.store.harness_connection(kind).map_err(internal)? else {
            return self.cached_models(kind);
        };

        let mut waiter = None;
        {
            let mut map = lock(&self.model_refreshes);
            if let Some(existing) = map.get(&kind) {
                let mut notified = Box::pin(existing.clone().notified_owned());
                notified.as_mut().enable();
                waiter = Some(notified);
            } else {
                map.insert(kind, Arc::new(tokio::sync::Notify::new()));
            }
        }
        if let Some(notified) = waiter {
            notified.await;
            return self.cached_models(kind);
        }

        struct RefreshGuard<'a> {
            map: &'a Mutex<HashMap<AdapterKind, Arc<tokio::sync::Notify>>>,
            kind: AdapterKind,
        }
        impl Drop for RefreshGuard<'_> {
            fn drop(&mut self) {
                if let Some(notify) = lock(self.map).remove(&self.kind) {
                    notify.notify_waiters();
                }
            }
        }
        let _guard = RefreshGuard {
            map: &self.model_refreshes,
            kind,
        };

        let key = enum_str(&kind);
        let args = self.args(kind, None)?;
        let home = self.options.home.as_deref();
        match zerohead_runner::models::discover(kind, Path::new(&conn.path), &args, home).await {
            Ok(discovered) => {
                let fetched_at = now_ms();
                let row = CachedModelCatalog {
                    catalog_key: key,
                    source: ModelSource::Discovered,
                    account_note: discovered.account_note.clone(),
                    cli_version: discovered.cli_version.clone().or(Some(conn.version)),
                    models: discovered.models.clone(),
                    fetched_at,
                    problem: None,
                };
                self.store.upsert_model_catalog(&row).map_err(internal)?;
                if let Some(engine) = engine {
                    engine.publish(
                        &CompanyId::from(""),
                        Event::HarnessModelsUpdated { harness: kind },
                    );
                }
                Ok(HarnessModels {
                    harness: kind,
                    source: ModelSource::Discovered,
                    account_note: row.account_note,
                    fetched_at: Some(fetched_at),
                    models: row.models,
                    problem: None,
                })
            }
            Err(problem) => {
                let existing = self.store.model_catalog(&key).map_err(internal)?;
                if let Some(mut row) = existing
                    && row.source == ModelSource::Discovered
                {
                    let _ = self
                        .store
                        .set_model_catalog_problem(&key, Some(&problem))
                        .map_err(internal)?;
                    if let Some(engine) = engine {
                        engine.publish(
                            &CompanyId::from(""),
                            Event::HarnessModelsUpdated { harness: kind },
                        );
                    }
                    row.problem = Some(problem);
                    return Ok(HarnessModels {
                        harness: kind,
                        source: row.source,
                        account_note: row.account_note,
                        fetched_at: Some(row.fetched_at),
                        models: row.models,
                        problem: row.problem,
                    });
                }
                let mut fallback = zerohead_runner::models::fallback_catalog(kind);
                fallback.problem = Some(problem);
                Ok(fallback)
            }
        }
    }

    /// How many agent tool installs are running. A restart would cut each, so an update waits for
    /// them as it does for runs (`plan/10` §5).
    pub fn installs_running(&self) -> usize {
        lock(&self.installs)
            .values()
            .filter(|run| run.state == InstallState::Running)
            .count()
    }

    /// Whether this harness's installer is running now.
    fn installing(&self, kind: AdapterKind) -> bool {
        lock(&self.installs)
            .get(&kind)
            .is_some_and(|run| run.state == InstallState::Running)
    }

    /// Disconnects a harness. The connection is forgotten first, so the owner can always stop
    /// agents from using it; then exactly what Connect added to its settings is removed. When
    /// that cannot be done, the answer says what was left, where and why. A run that is already
    /// going is not stopped; no new one starts.
    pub fn disconnect(&self, kind: AdapterKind) -> Outcome<(HarnessInfo, Option<String>)> {
        let spec = Self::spec(kind)?;
        self.cancel_sign_in(kind)?;
        let mut notice = None;
        if let Some(connection) = self.store.harness_connection(kind).map_err(internal)? {
            self.store
                .delete_harness_connection(kind)
                .map_err(internal)?;
            if let Some(file) = &connection.settings_file {
                let removed = match self.home() {
                    Some(home) => harness::remove_settings_entry(kind, &home),
                    None => Err("zerohead could not find the home folder".to_owned()),
                };
                if let Err(why) = removed {
                    notice = Some(format!(
                        "{} is disconnected. zerohead left its entry in {file} because {}; remove it yourself.",
                        spec.label,
                        why.trim_end_matches('.')
                    ));
                }
            }
        }
        self.store
            .delete_model_catalog(&enum_str(&kind))
            .map_err(internal)?;
        Ok((self.info(kind)?, notice))
    }

    /// Drops the pending wake-ups of this harness's agents that were made more than seven days
    /// before `now`, in every company, and says so in each company's activity log. Returns how
    /// many. A wake-up that old is not what the owner means to start by pressing Connect.
    pub fn drop_stale_wakeups(&self, kind: AdapterKind, now: i64) -> Outcome<usize> {
        const WEEK_MS: i64 = 7 * 24 * 60 * 60 * 1000;
        let mut dropped = 0;
        for company in self.store.list_companies().map_err(internal)? {
            let db = self.store.company(&company.id).map_err(internal)?;
            let agents = db.list_agents().map_err(internal)?;
            for wakeup in db.pending_wakeups().map_err(internal)? {
                let Some(agent) = agents
                    .iter()
                    .find(|agent| agent.id == wakeup.agent_id && agent.adapter == kind)
                else {
                    continue;
                };
                if now - wakeup.created_at <= WEEK_MS {
                    continue;
                }
                db.drop_wakeup(&wakeup.id).map_err(internal)?;
                db.add_activity(
                    &zerohead_core::Actor::System,
                    "wakeup.dropped",
                    "agent",
                    agent.id.as_str(),
                    serde_json::json!({
                        "reason": format!(
                            "It waited more than 7 days for {} to be connected.",
                            spec_label(kind)
                        ),
                        "task_id": wakeup.task_id,
                    }),
                )
                .map_err(internal)?;
                dropped += 1;
            }
        }
        Ok(dropped)
    }

    /// The agents of a company whose harness is not connected, with how many wake-ups wait for
    /// each.
    pub fn waiting(&self, company_id: &zerohead_core::CompanyId) -> Outcome<Vec<HarnessWaiting>> {
        let db = self
            .store
            .company(company_id)
            .map_err(|error| match error {
                zerohead_store::StoreError::NotFound(what) => RpcError::not_found(what),
                other => internal(other),
            })?;
        let connected: Vec<AdapterKind> = self
            .store
            .list_harness_connections()
            .map_err(internal)?
            .into_iter()
            .map(|connection| connection.harness)
            .collect();
        let agents = db.list_agents().map_err(internal)?;
        let wakeups = db.pending_wakeups().map_err(internal)?;
        let mut out = Vec::new();
        for agent in agents {
            if !harness::is_harness(agent.adapter) || connected.contains(&agent.adapter) {
                continue;
            }
            let runs = wakeups
                .iter()
                .filter(|wakeup| wakeup.agent_id == agent.id)
                .count() as u32;
            if runs > 0 {
                out.push(HarnessWaiting {
                    agent_id: agent.id,
                    harness: agent.adapter,
                    runs,
                });
            }
        }
        Ok(out)
    }

    /// What an install of `kind` would run, or why it cannot be started (not counting an install
    /// that is already running, which is checked where the run is recorded).
    fn install_plan(&self, kind: AdapterKind) -> Outcome<InstallPlan> {
        let spec = Self::spec(kind)?;
        let plan = self.plan(kind).ok_or_else(|| {
            RpcError::invalid(format!(
                "zerohead cannot install {} on this computer. Follow {} and then press Connect.",
                spec.label, spec.vendor_url
            ))
        })?;
        if self
            .store
            .harness_connection(kind)
            .map_err(internal)?
            .is_some()
        {
            return Err(RpcError::conflict(format!(
                "{} is connected already.",
                spec.label
            )));
        }
        if harness::locate(
            kind,
            None,
            self.home().as_deref(),
            self.options.search.as_deref(),
        )
        .ok()
        .flatten()
        .is_some()
        {
            return Err(RpcError::conflict(format!(
                "{} is installed already. Press Connect.",
                spec.label
            )));
        }
        Ok(plan)
    }

    /// Starts the vendor's installer in the background; its output is in [`HarnessInfo`]'s
    /// `install.run`, and it never starts an agent run.
    ///
    /// `confirm` must be the exact command that will run (the app sends it from the second
    /// press only); anything else is refused and nothing runs.
    pub fn start_install(
        self: &Arc<Self>,
        kind: AdapterKind,
        confirm: Option<&str>,
    ) -> Outcome<HarnessInfo> {
        let plan = self.install_plan(kind)?;
        if confirm != Some(plan.shown.as_str()) {
            return Err(RpcError::invalid(format!(
                "to install {}, confirm the command it runs: send it as `confirm`: {}",
                Self::spec(kind)?.label,
                plan.shown
            )));
        }
        {
            // Checked and recorded under one lock, so two starts cannot both run.
            let mut runs = lock(&self.installs);
            if self.held.load(Ordering::Acquire) > 0 {
                return Err(RpcError::conflict(format!(
                    "zerohead is updating; install {} when it is done.",
                    Self::spec(kind)?.label
                )));
            }
            if runs
                .get(&kind)
                .is_some_and(|run| run.state == InstallState::Running)
            {
                return Err(RpcError::conflict(format!(
                    "{} is being installed already.",
                    Self::spec(kind)?.label
                )));
            }
            runs.insert(
                kind,
                HarnessInstallRun {
                    state: InstallState::Running,
                    output: vec![format!("$ {}", plan.shown)],
                    started_at: now_ms(),
                    finished_at: None,
                    error: None,
                },
            );
        }
        let this = self.clone();
        tokio::runtime::Handle::current().spawn(async move {
            let writer = this.clone();
            let result = harness::run_install(&plan, this.options.home.as_deref(), move |line| {
                if let Some(run) = lock(&writer.installs).get_mut(&kind) {
                    harness::keep_tail(&mut run.output, line);
                }
            })
            .await;
            if let Some(run) = lock(&this.installs).get_mut(&kind) {
                run.finished_at = Some(now_ms());
                match result {
                    Ok(()) => run.state = InstallState::Succeeded,
                    Err(why) => {
                        run.state = InstallState::Failed;
                        run.error = Some(why);
                    }
                }
            }
        });
        self.info(kind)
    }

    /// Runs the tool's own sign-in in the background (`sign_in::run`). The address it gives is in
    /// [`HarnessInfo::signing_in`]. One that is going already goes on, so a second press or
    /// another device sees the same one. A tool that turns out to be signed in is left as it is.
    pub(crate) fn start_sign_in(
        self: &Arc<Self>,
        kind: AdapterKind,
        engine: &zerohead_engine::Engine,
    ) -> Outcome<HarnessInfo> {
        let spec = Self::spec(kind)?;
        let Some(means) = sign_in::means(kind) else {
            return Err(RpcError::invalid(format!(
                "{} asks questions that need a terminal, so zerohead cannot sign you in to it.",
                spec.label
            )));
        };
        let program = self.program(kind, None)?;
        let (code, pasted) = mpsc::channel(1);
        let stop = CancellationToken::new();
        {
            let mut all = lock(&self.sign_ins);
            if self.is_held() {
                return Err(RpcError::conflict(format!(
                    "zerohead is updating; sign in to {} when it is done.",
                    spec.label
                )));
            }
            if all
                .get(&kind)
                .is_some_and(|one| one.shown.state != HarnessSignInState::Failed)
            {
                drop(all);
                return self.info(kind);
            }
            all.insert(
                kind,
                SigningIn {
                    shown: HarnessSignIn {
                        state: HarnessSignInState::Starting,
                        url: None,
                        code: None,
                        takes_code: means.takes_code(),
                        on_computer: false,
                        error: None,
                        started_at: now_ms(),
                    },
                    code,
                    stop: stop.clone(),
                },
            );
        }
        let (this, engine) = (self.clone(), engine.clone());
        tokio::runtime::Handle::current().spawn(async move {
            let (writer, hears) = (this.clone(), stop.clone());
            let told = move |said| {
                writer.while_signing_in(kind, &hears, |shown| {
                    match said {
                        Said::Url(url) if shown.url.is_none() => shown.url = Some(url),
                        Said::Code(code) if shown.code.is_none() => shown.code = Some(code),
                        _ => return,
                    }
                    // With a code to type, the address alone is half of it.
                    if shown.state == HarnessSignInState::Starting
                        && shown.url.is_some()
                        && (!means.shows_code() || shown.code.is_some())
                    {
                        shown.state = HarnessSignInState::Waiting;
                    }
                });
            };
            let work = async {
                let found = this.look(kind, &program, &[]).await;
                if found.check.sign_in == SignIn::SignedIn {
                    return Ok(());
                }
                let home = this.options.home.as_deref();
                match &means {
                    SignInMeans::Command(plan) => {
                        sign_in::run(plan, &program, home, told, pasted).await?;
                    }
                    SignInMeans::Connection(tool, way) => {
                        if means.on_computer() {
                            this.while_signing_in(kind, &stop, |shown| {
                                shown.on_computer = true;
                                shown.state = HarnessSignInState::Waiting;
                            });
                        }
                        let address = |url| told(Said::Url(url));
                        zerohead_runner::acp::sign_in(*tool, *way, &program, &[], home, address)
                            .await?;
                    }
                }
                this.while_signing_in(kind, &stop, |shown| shown.state = HarnessSignInState::Finishing);
                let found = this.look(kind, &program, &[]).await;
                if found.check.sign_in == SignIn::NotSignedIn {
                    return Err(SignInFailure::Refused);
                }
                Ok(())
            };
            // Cancelled: whoever did that took the entry away, and the program goes with `work`.
            let ended = tokio::select! {
                ended = work => ended,
                () = stop.cancelled() => return,
            };
            match ended {
                Ok(()) => {
                    {
                        let mut all = lock(&this.sign_ins);
                        if stop.is_cancelled() {
                            return;
                        }
                        all.remove(&kind);
                    }
                    let clears = engine.clone();
                    let _ = tokio::task::spawn_blocking(move || {
                        clears.clear_auth_cooldown_for_adapter(kind);
                    })
                    .await;
                    let _ = this.refresh_models(kind, Some(&engine)).await;
                }
                Err(why) => this.while_signing_in(kind, &stop, |shown| {
                    let label = spec.label;
                    shown.error = Some(match why {
                        SignInFailure::DidNotStart => format!("{label} did not start."),
                        SignInFailure::NoAddress => format!(
                            "{label} gave no page to sign in on. Check that this computer is online, and that {label} is up to date."
                        ),
                        SignInFailure::TimedOut => "It took longer than 15 minutes.".to_owned(),
                        SignInFailure::Refused if shown.state == HarnessSignInState::Finishing && shown.takes_code => {
                            "The code did not work. Sign in again to get a new one.".to_owned()
                        }
                        SignInFailure::Refused => format!("{label} did not sign you in."),
                    });
                    shown.state = HarnessSignInState::Failed;
                    shown.url = None;
                    shown.code = None;
                }),
            }
        });
        self.info(kind)
    }

    /// Changes what is shown of the sign-in that `stop` belongs to. Once that is cancelled, which
    /// happens under the same lock, another one may stand in its place.
    fn while_signing_in(
        &self,
        kind: AdapterKind,
        stop: &CancellationToken,
        change: impl FnOnce(&mut HarnessSignIn),
    ) {
        let mut all = lock(&self.sign_ins);
        if let Some(one) = all.get_mut(&kind).filter(|_| !stop.is_cancelled()) {
            change(&mut one.shown);
        }
    }

    /// Gives the tool the code its page showed the owner. It is kept nowhere.
    pub(crate) fn sign_in_code(
        &self,
        kind: AdapterKind,
        code: &Zeroizing<String>,
    ) -> Outcome<HarnessInfo> {
        Self::spec(kind)?;
        let code = code.trim();
        // One line: a second one would answer whatever the tool asks next.
        if code.is_empty() || code.len() > 4096 || code.chars().any(char::is_control) {
            return Err(RpcError::invalid("Paste the code from the page."));
        }
        {
            let mut all = lock(&self.sign_ins);
            let one = all
                .get_mut(&kind)
                .filter(|one| {
                    one.shown.takes_code && one.shown.state == HarnessSignInState::Waiting
                })
                .ok_or_else(|| {
                    RpcError::conflict("No sign-in waits for a code. Start it again.")
                })?;
            one.code
                .try_send(Zeroizing::new(code.to_owned()))
                .map_err(|_| RpcError::conflict("No sign-in waits for a code. Start it again."))?;
            one.shown.state = HarnessSignInState::Finishing;
        }
        self.info(kind)
    }

    /// Ends a sign-in that is going, and forgets one that failed.
    pub(crate) fn cancel_sign_in(&self, kind: AdapterKind) -> Outcome<HarnessInfo> {
        {
            let mut all = lock(&self.sign_ins);
            if let Some(one) = all.remove(&kind) {
                one.stop.cancel();
            }
        }
        self.info(kind)
    }

    /// Runs the vendor's installer here and now, for the command line, printing each line.
    pub async fn install_now(
        &self,
        kind: AdapterKind,
        line: impl Fn(String) + Send + Sync + 'static,
    ) -> Outcome<()> {
        let plan = self.install_plan(kind)?;
        line(format!("$ {}", plan.shown));
        harness::run_install(&plan, self.options.home.as_deref(), line)
            .await
            .map_err(RpcError::invalid)
    }
}

/// The three words for a state, for the command line.
pub fn state_words(info: &HarnessInfo) -> &'static str {
    match info.state {
        HarnessState::NotInstalled => "not installed",
        HarnessState::NotConnected => "installed, not connected",
        HarnessState::Connected if info.missing => "connected, but the program is gone",
        HarnessState::Connected => "connected",
    }
}

fn spec_label(kind: AdapterKind) -> &'static str {
    harness::spec(kind).map_or("the agent tool", |spec| spec.label)
}

// Keep shadowed passive names in storage so removing a Markdown command reveals them again.
fn visible_commands(mut catalog: HarnessCommands) -> HarnessCommands {
    catalog.commands.sort_by_key(|entry| match entry.source {
        HarnessCommandSource::Disk => 0,
        HarnessCommandSource::Builtin => 1,
        HarnessCommandSource::Passive => 2,
    });
    catalog.commands.sort_by(|a, b| a.name.cmp(&b.name));
    catalog.commands.dedup_by(|a, b| a.name == b.name);
    catalog
}

impl Harnesses {
    fn with_dirs<T>(&self, f: impl FnOnce(CommandDirs<'_>) -> T) -> Outcome<T> {
        let home = self
            .home()
            .ok_or_else(|| RpcError::internal("Home folder unavailable."))?;
        let cwd = std::env::current_dir().map_err(internal)?;
        let xdg = std::env::var_os("XDG_CONFIG_HOME").map(PathBuf::from);
        Ok(f(CommandDirs {
            home: &home,
            cwd: &cwd,
            xdg_config_home: xdg.as_deref(),
        }))
    }

    pub(crate) fn command_prompt(&self, kind: AdapterKind, name: &str) -> Outcome<String> {
        self.with_dirs(|dirs| dirs.read_prompt(kind, name))?
            .ok_or_else(|| {
                RpcError::conflict("Command unavailable. Refresh commands on this computer.")
            })
    }

    fn stored_commands(&self, harness: AdapterKind) -> Outcome<HarnessCommands> {
        Ok(self
            .store
            .harness_commands(harness)
            .map_err(internal)?
            .unwrap_or_else(|| HarnessCommands {
                harness,
                cli_version: None,
                discovered_at: None,
                commands: commands::builtins(harness),
            }))
    }

    pub(crate) fn cached_commands(&self, kind: AdapterKind) -> Outcome<HarnessCommands> {
        Self::spec(kind)?;
        self.stored_commands(kind).map(visible_commands)
    }

    fn replace_commands(
        &self,
        harness: AdapterKind,
        source: HarnessCommandSource,
        entries: Vec<HarnessCommandEntry>,
        events: &broadcast::Sender<InstallEvent>,
    ) -> Outcome<HarnessCommands> {
        // Serialize read/merge/write, including concurrent init and local refresh.
        let _guard = lock(&self.command_update);
        let mut catalog = self.stored_commands(harness)?;
        let previous = visible_commands(catalog.clone());
        let mut next: Vec<_> = catalog
            .commands
            .iter()
            .filter(|entry| entry.source != source && entry.source != HarnessCommandSource::Builtin)
            .cloned()
            .collect();
        next.extend(commands::builtins(harness));
        next.extend(entries);
        next.sort_by(|a, b| {
            a.name
                .cmp(&b.name)
                .then_with(|| (a.source as u8).cmp(&(b.source as u8)))
        });
        let version = self
            .store
            .harness_connection(harness)
            .map_err(internal)?
            .map(|c| c.version)
            .filter(|s| {
                !s.is_empty()
                    && s.len() <= 64
                    && s.bytes()
                        .all(|b| b.is_ascii_alphanumeric() || b".-+".contains(&b))
            });
        if catalog.discovered_at.is_some()
            && next == catalog.commands
            && version == catalog.cli_version
        {
            return Ok(previous);
        }
        catalog.commands = next;
        catalog.cli_version = version;
        catalog.discovered_at = Some(now_ms());
        self.store
            .upsert_harness_commands(&catalog)
            .map_err(internal)?;
        let current = visible_commands(catalog);
        if current.commands != previous.commands || current.cli_version != previous.cli_version {
            let _ = events.send(InstallEvent::HarnessCommandsUpdated { harness });
        }
        Ok(current)
    }

    pub(crate) fn observe_commands(
        &self,
        kind: AdapterKind,
        names: &[String],
        events: &broadcast::Sender<InstallEvent>,
    ) {
        if kind == AdapterKind::ClaudeCode {
            let _ = self.replace_commands(
                kind,
                HarnessCommandSource::Passive,
                commands::passive_commands(names),
                events,
            );
        }
    }

    pub(crate) fn commands(
        &self,
        p: HarnessCommandsParams,
        events: &broadcast::Sender<InstallEvent>,
    ) -> Outcome<HarnessCommandsResult> {
        let refresh = p.refresh.unwrap_or(false);
        let mut catalogs = Vec::new();
        for kind in p
            .harness
            .map(|k| vec![k])
            .unwrap_or_else(|| harness::HARNESSES.to_vec())
        {
            Self::spec(kind)?;
            catalogs.push(if refresh {
                let disk = self.with_dirs(|dirs| dirs.discover(kind))?;
                self.replace_commands(kind, HarnessCommandSource::Disk, disk, events)?
            } else {
                self.cached_commands(kind)?
            });
        }
        Ok(HarnessCommandsResult { catalogs })
    }
}
