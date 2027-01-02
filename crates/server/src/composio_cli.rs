//! Composio's CLI: find it, install it after the command is shown, sign in, and connect an app
//! through it (`plan/28`, `plan/72`). Nothing here starts a run. The project key stays for triggers
//! and for owners who already have one.
//!
//! A session key from `login --no-wait` lives only inside the task that waits with `login --key`.
//! It is not stored, logged or returned. The address the owner opens is returned while the wait
//! is on, and nowhere else.

use std::collections::HashSet;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::Mutex as StdMutex;
use std::time::Duration;

use serde_json::json;
use tokio::io::{AsyncBufReadExt, AsyncRead, BufReader};
use tokio::process::Command;
use tokio_util::sync::CancellationToken;
use zerohead_connectors as zc;
use zerohead_core::{
    Actor, ComposioAccountStatus, ComposioCalls, ComposioCliInstall, ComposioCliPhase,
    ComposioCliStatus, ComposioConnectParams, ComposioConnectResult, ComposioKeyState,
    ConnectorApproval, ConnectorId, Event, RpcError,
};
use zerohead_store::{ComposioConnectorPatch, NewComposioConnector};

use crate::AppState;
use crate::composio::{self, blocking};
use crate::rpc::{Failure, Outcome};

const CONSUMER_NOTICE: &str = "Sign-in through Composio's CLI uses your consumer project. Apps \
     you connected with a project key are not in this list. Use a project key instead to see those.";
const NOT_INSTALLED: &str =
    "Composio's CLI is not installed. Read the command, then press Install.";
const NO_PROGRAM: &str = "Composio has no program for this system.";

/// What a test (or a later caller) uses instead of the real installer and the `PATH` lookup.
#[derive(Clone, Debug)]
pub struct ComposioCliOptions {
    /// The `composio` program. None: look on `PATH` and in `~/.local/bin`, unless `search_path`
    /// is false.
    pub program: Option<PathBuf>,
    /// The install command that is shown and run. None: Composio's pinned installer.
    pub install_command: Option<String>,
    /// When false, a missing `program` is "not installed" and `PATH` is not searched. Tests set
    /// this so a real `composio` on the machine is never run.
    pub search_path: bool,
}

impl Default for ComposioCliOptions {
    fn default() -> Self {
        Self {
            program: None,
            install_command: None,
            search_path: true,
        }
    }
}

struct Waiting {
    cancel: CancellationToken,
    login_url: String,
}

struct InstallRun {
    state: Option<String>,
    output: Vec<String>,
    error: Option<String>,
}

/// In-memory sign-in and install, beside the sealed project key.
pub(crate) struct CliSession {
    options: StdMutex<ComposioCliOptions>,
    wait: StdMutex<Option<Waiting>>,
    install: StdMutex<InstallRun>,
}

impl Default for CliSession {
    fn default() -> Self {
        Self {
            options: StdMutex::new(ComposioCliOptions::default()),
            wait: StdMutex::new(None),
            install: StdMutex::new(InstallRun {
                state: None,
                output: Vec::new(),
                error: None,
            }),
        }
    }
}

impl CliSession {
    pub(crate) fn configure(&self, options: ComposioCliOptions) {
        *self.options.lock().unwrap_or_else(|p| p.into_inner()) = options;
    }

    fn options(&self) -> ComposioCliOptions {
        self.options
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clone()
    }
}

fn lock<T>(mutex: &StdMutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|p| p.into_inner())
}

/// True when link, listings and tool calls go through the CLI.
pub(crate) async fn calls_use_cli(state: &AppState) -> Outcome<bool> {
    let store = state.store.clone();
    let via = blocking(move || Ok(store.get_composio_config()?.calls_via)).await?;
    Ok(via.as_deref() == Some("cli"))
}

pub(crate) async fn status(state: &AppState) -> Outcome<ComposioCliStatus> {
    assemble(state, None).await
}

pub(crate) async fn login(state: &AppState) -> Outcome<ComposioCliStatus> {
    if !zc::sign_in_offered() {
        return Err(RpcError::invalid(NO_PROGRAM).into());
    }
    let program = match resolve_program(state) {
        Some(path) => path,
        None => return Err(RpcError::invalid(NOT_INSTALLED).into()),
    };
    let cancel = CancellationToken::new();
    let cli = zc::ComposioCli::new(program.clone());
    let version = cli.version(&cancel).await.map_err(cli_err)?;
    if !zc::version_ok(&version) {
        return Err(RpcError::invalid(zc::version_words(&version)).into());
    }
    state
        .connectors
        .gateway
        .set_composio_cli_program(program.clone());
    if lock(&state.composio.cli.wait).is_some() {
        return assemble(state, Some(version)).await;
    }
    match cli.login_start(&cancel).await {
        Ok(start) => {
            let url = start.login_url.clone();
            let key = start.cli_key;
            let child_cancel = CancellationToken::new();
            *lock(&state.composio.cli.wait) = Some(Waiting {
                cancel: child_cancel.clone(),
                login_url: url,
            });
            let background = state.clone();
            let program = program.clone();
            tokio::spawn(async move {
                let cli = zc::ComposioCli::new(program);
                let waited = cli.login_wait(&key, zc::LOGIN_WAIT, &child_cancel).await;
                drop(key);
                finish_login(&background, waited.is_ok()).await;
            });
            assemble(state, Some(version)).await
        }
        Err(_) => {
            if let Ok(Some(who)) = cli.whoami(&cancel).await {
                remember_signed_in(state, who.email).await?;
            }
            assemble(state, Some(version)).await
        }
    }
}

pub(crate) async fn logout(state: &AppState) -> Outcome<ComposioCliStatus> {
    if let Some(wait) = lock(&state.composio.cli.wait).take() {
        wait.cancel.cancel();
    }
    if let Some(program) = resolve_program(state) {
        let cli = zc::ComposioCli::new(program);
        let cancel = CancellationToken::new();
        let _ = cli.logout(&cancel).await;
    }
    let store = state.store.clone();
    blocking(move || {
        let config = store.get_composio_config()?;
        let via = if config.api_key_sealed.is_some() {
            Some("key")
        } else {
            None
        };
        store.set_composio_calls(via, None)?;
        Ok(())
    })
    .await?;
    let status = composio::status(state).await?;
    state.composio.notify(status);
    assemble(state, None).await
}

pub(crate) async fn install(state: &AppState, confirm: &str) -> Outcome<ComposioCliStatus> {
    if !zc::sign_in_offered() {
        return Err(RpcError::invalid(NO_PROGRAM).into());
    }
    let command = install_command(state);
    if confirm != command {
        return Err(RpcError::invalid(format!(
            "to install Composio's CLI, confirm the command it runs: send it as `confirm`: {command}"
        ))
        .into());
    }
    {
        let mut run = lock(&state.composio.cli.install);
        if run.state.as_deref() == Some("running") {
            return Err(RpcError::conflict("Composio's CLI is being installed already.").into());
        }
        run.state = Some("running".to_owned());
        run.output = vec![format!("$ {command}")];
        run.error = None;
    }
    let command = command.clone();
    let background = state.clone();
    tokio::spawn(async move {
        let result = run_install(&command).await;
        let mut run = lock(&background.composio.cli.install);
        match result {
            Ok(lines) => {
                run.output.extend(lines);
                run.state = Some("succeeded".to_owned());
                run.error = None;
            }
            Err(message) => {
                run.state = Some("failed".to_owned());
                run.error = Some(message);
            }
        }
    });
    assemble(state, None).await
}

/// Connects one app with `composio link`, under the same connector record as a project key.
pub(crate) async fn connect(
    state: &AppState,
    p: ComposioConnectParams,
    cancel: &CancellationToken,
) -> Outcome<ComposioConnectResult> {
    let toolkit_slug = p.toolkit.trim().to_ascii_lowercase();
    if toolkit_slug.is_empty() {
        return Err(RpcError::invalid("choose a toolkit first").into());
    }
    let program = resolve_program(state).ok_or_else(|| RpcError::invalid(NOT_INSTALLED))?;
    let cli = zc::ComposioCli::new(program.clone());
    let version = cli.version(cancel).await.map_err(cli_err)?;
    if !zc::version_ok(&version) {
        return Err(RpcError::invalid(zc::version_words(&version)).into());
    }
    state.connectors.gateway.set_composio_cli_program(program);
    // An account the owner connected at Composio before needs no second sign-in.
    if let Some(connected) = adopt(state, &p, &cli, &toolkit_slug, cancel).await? {
        return Ok(connected);
    }
    let link = cli.link(&toolkit_slug, cancel).await.map_err(cli_err)?;
    let pinned = UNVERSIONED.to_owned();
    let display_name = p
        .name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| app_name(&toolkit_slug))
        .to_owned();
    let account_id = link.connected_account_id.clone();
    let prior_active_ids: HashSet<String> = if account_id.is_none() {
        cli.accounts(cancel)
            .await
            .unwrap_or_default()
            .into_iter()
            .filter(|a| {
                a.toolkit_slug.eq_ignore_ascii_case(&toolkit_slug)
                    && composio::map_status(&a.status) == ComposioAccountStatus::Active
            })
            .map(|a| a.id)
            .collect()
    } else {
        HashSet::new()
    };
    let redirect = link.redirect_url.clone();
    let (connector, created) = {
        let store = state.store.clone();
        let company_id = p.company_id.clone();
        let toolkit = toolkit_slug.clone();
        let account_id = account_id.clone();
        let req_connector = p.connector_id.clone();
        let req_slug = p.slug.clone();
        let pinned = pinned.clone();
        blocking(move || {
            let db = store.company(&company_id)?;
            let existing = if let Some(id) = req_connector {
                Some(db.get_stored_connector(&id)?)
            } else {
                db.find_composio_connector_by_toolkit(&toolkit)?
            };
            let slugs: Vec<String> = db.list_connectors()?.into_iter().map(|c| c.slug).collect();
            if let Some(prev) = existing {
                let updated = db.update_composio_connector(
                    &prev.connector.id,
                    ComposioConnectorPatch {
                        account_id: Some(account_id),
                        account_status: Some(ComposioAccountStatus::Pending),
                        user_id: Some(Some(zc::CLI_USER_ID.to_owned())),
                        retire_approvals: true,
                        ..ComposioConnectorPatch::default()
                    },
                )?;
                let _ = db.add_activity(
                    &Actor::User,
                    "composio.reconnected",
                    "connector",
                    updated.id.as_str(),
                    json!({"toolkit": toolkit, "status": "pending"}),
                );
                Ok((updated, false))
            } else {
                let slug = composio::pick_unique_slug(req_slug.as_deref(), &toolkit, &slugs)?;
                let created = db.create_composio_connector(NewComposioConnector {
                    id: ConnectorId::new(),
                    slug,
                    name: display_name,
                    toolkit,
                    version: pinned,
                    account_id,
                    account_status: ComposioAccountStatus::Pending,
                    auth_config_id: None,
                    user_id: Some(zc::CLI_USER_ID.to_owned()),
                    imported: false,
                    approval: ConnectorApproval::Always,
                })?;
                let _ = db.add_activity(
                    &Actor::User,
                    "composio.connected",
                    "connector",
                    created.id.as_str(),
                    json!({"toolkit": toolkit_slug_of(&created), "status": "pending"}),
                );
                Ok((created, true))
            }
        })
        .await?
    };
    if created {
        state.engine.publish(
            &p.company_id,
            Event::ConnectorCreated {
                connector: connector.clone(),
            },
        );
    } else {
        state.engine.publish(
            &p.company_id,
            Event::ConnectorUpdated {
                connector: connector.clone(),
            },
        );
    }
    spawn_cli_poller(
        state.clone(),
        p.company_id.clone(),
        connector.id.clone(),
        toolkit_slug,
        account_id.clone(),
        prior_active_ids,
    );
    Ok(ComposioConnectResult {
        connector,
        redirect_url: Some(redirect),
        connected_account_id: account_id,
        status: ComposioAccountStatus::Pending,
    })
}

/// The CLI runs the newest version of a tool, so there is none to pin.
const UNVERSIONED: &str = "unversioned";

fn app_name(toolkit: &str) -> &str {
    zc::approved_app(toolkit).map_or(toolkit, |app| app.name)
}

/// Uses an account of this app that is signed in at Composio and that no connector of the company
/// has. None: the owner has to sign in. One that works already is left alone, because then the
/// owner wants another account.
async fn adopt(
    state: &AppState,
    p: &ComposioConnectParams,
    cli: &zc::ComposioCli,
    toolkit: &str,
    cancel: &CancellationToken,
) -> Outcome<Option<ComposioConnectResult>> {
    let Ok(accounts) = cli.accounts(cancel).await else {
        return Ok(None);
    };
    let active: Vec<String> = accounts
        .into_iter()
        .filter(|account| {
            account.toolkit_slug.eq_ignore_ascii_case(toolkit)
                && composio::map_status(&account.status) == ComposioAccountStatus::Active
        })
        .map(|account| account.id)
        .collect();
    if active.is_empty() {
        return Ok(None);
    }
    let store = state.store.clone();
    let (company_id, toolkit) = (p.company_id.clone(), toolkit.to_owned());
    let (again, slug, name) = (p.connector_id.clone(), p.slug.clone(), p.name.clone());
    let made = blocking(move || {
        let db = store.company(&company_id)?;
        let all = db.list_connectors()?;
        let previous = match again {
            Some(id) => Some(db.get_stored_connector(&id)?),
            None => db.find_composio_connector_by_toolkit(&toolkit)?,
        };
        let previous = previous.map(|stored| stored.connector);
        let own = previous
            .as_ref()
            .and_then(|connector| connector.composio.as_ref());
        if own.is_some_and(|composio| composio.account_status == ComposioAccountStatus::Active) {
            return Ok(None);
        }
        let used: HashSet<&str> = all
            .iter()
            .filter(|connector| {
                previous
                    .as_ref()
                    .is_none_or(|previous| previous.id != connector.id)
            })
            .filter_map(|connector| connector.composio.as_ref()?.account_id.as_deref())
            .collect();
        let before = own.and_then(|composio| composio.account_id.as_deref());
        let free = || active.iter().filter(|id| !used.contains(id.as_str()));
        let Some(account) = free()
            .find(|id| Some(id.as_str()) == before)
            .or_else(|| free().next())
            .cloned()
        else {
            return Ok(None);
        };
        let (connector, what) = if let Some(previous) = previous {
            let updated = db.update_composio_connector(
                &previous.id,
                ComposioConnectorPatch {
                    account_id: Some(Some(account.clone())),
                    account_status: Some(ComposioAccountStatus::Active),
                    user_id: Some(Some(zc::CLI_USER_ID.to_owned())),
                    retire_approvals: true,
                    ..ComposioConnectorPatch::default()
                },
            )?;
            (updated, "composio.reconnected")
        } else {
            let slugs: Vec<String> = all.iter().map(|c| c.slug.clone()).collect();
            let name = name.as_deref().map(str::trim).filter(|s| !s.is_empty());
            let created = db.create_composio_connector(NewComposioConnector {
                id: ConnectorId::new(),
                slug: composio::pick_unique_slug(slug.as_deref(), &toolkit, &slugs)?,
                name: name.unwrap_or_else(|| app_name(&toolkit)).to_owned(),
                toolkit: toolkit.clone(),
                version: UNVERSIONED.to_owned(),
                account_id: Some(account.clone()),
                account_status: ComposioAccountStatus::Active,
                auth_config_id: None,
                user_id: Some(zc::CLI_USER_ID.to_owned()),
                imported: false,
                approval: ConnectorApproval::Always,
            })?;
            (created, "composio.connected")
        };
        let _ = db.add_activity(
            &Actor::User,
            what,
            "connector",
            connector.id.as_str(),
            json!({"toolkit": toolkit, "status": "active"}),
        );
        Ok(Some((connector, account, what == "composio.connected")))
    })
    .await?;
    Ok(made.map(|(connector, account, created)| {
        let told = connector.clone();
        state.engine.publish(
            &p.company_id,
            if created {
                Event::ConnectorCreated { connector: told }
            } else {
                Event::ConnectorUpdated { connector: told }
            },
        );
        ComposioConnectResult {
            connector,
            redirect_url: None,
            connected_account_id: Some(account),
            status: ComposioAccountStatus::Active,
        }
    }))
}

/// Refreshes CLI-connected accounts from `connected-accounts list`. Project-key accounts are
/// left to the key path.
pub(crate) async fn refresh_accounts(
    state: &AppState,
    company_id: &zerohead_core::CompanyId,
    connectors: &mut [zerohead_core::Connector],
    cancel: &CancellationToken,
) -> Outcome<()> {
    let Some(program) = resolve_program(state) else {
        return Ok(());
    };
    let cli = zc::ComposioCli::new(program);
    let remote = match cli.accounts(cancel).await {
        Ok(items) => items,
        Err(_) => return Ok(()),
    };
    let mut bound_ids: HashSet<String> = connectors
        .iter()
        .filter_map(|conn| conn.composio.as_ref()?.account_id.clone())
        .collect();
    for conn in connectors.iter_mut() {
        let Some(comp) = conn.composio.as_ref() else {
            continue;
        };
        if comp.user_id.as_deref() != Some(zc::CLI_USER_ID) {
            continue;
        }
        let (found, bind_id) = if let Some(acct_id) = comp.account_id.as_deref() {
            let Some(found) = remote.iter().find(|item| item.id == acct_id) else {
                continue;
            };
            (found, None)
        } else if comp.account_status == ComposioAccountStatus::Pending {
            let found = remote
                .iter()
                .find(|item| {
                    item.toolkit_slug.eq_ignore_ascii_case(&comp.toolkit)
                        && composio::map_status(&item.status) == ComposioAccountStatus::Active
                        && !bound_ids.contains(&item.id)
                })
                .or_else(|| {
                    remote.iter().find(|item| {
                        item.toolkit_slug.eq_ignore_ascii_case(&comp.toolkit)
                            && composio::map_status(&item.status) == ComposioAccountStatus::Active
                    })
                });
            let Some(found) = found else {
                continue;
            };
            bound_ids.insert(found.id.clone());
            (found, Some(found.id.clone()))
        } else {
            continue;
        };
        let mut next = composio::map_status(&found.status);
        if next == ComposioAccountStatus::Expired
            && matches!(
                comp.account_status,
                ComposioAccountStatus::Pending | ComposioAccountStatus::Failed
            )
        {
            next = ComposioAccountStatus::Failed;
        }
        if next == comp.account_status && bind_id.is_none() {
            continue;
        }
        let store = state.store.clone();
        let cid = company_id.clone();
        let kid = conn.id.clone();
        if let Ok(updated) = blocking(move || {
            let db = store.company(&cid)?;
            Ok(db.update_composio_connector(
                &kid,
                ComposioConnectorPatch {
                    account_id: bind_id.map(Some),
                    account_status: Some(next),
                    ..ComposioConnectorPatch::default()
                },
            )?)
        })
        .await
        {
            state.engine.publish(
                company_id,
                Event::ConnectorUpdated {
                    connector: updated.clone(),
                },
            );
            *conn = updated;
        }
    }
    Ok(())
}

pub(crate) fn is_cli_connector(connector: &zerohead_core::Connector) -> bool {
    connector
        .composio
        .as_ref()
        .and_then(|comp| comp.user_id.as_deref())
        == Some(zc::CLI_USER_ID)
}

fn toolkit_slug_of(connector: &zerohead_core::Connector) -> String {
    connector
        .composio
        .as_ref()
        .map(|comp| comp.toolkit.clone())
        .unwrap_or_default()
}

async fn finish_login(state: &AppState, ok: bool) {
    let waiting = lock(&state.composio.cli.wait).take();
    let cancelled = waiting
        .as_ref()
        .is_some_and(|wait| wait.cancel.is_cancelled());
    if !ok || cancelled {
        return;
    }
    {
        let cancel = CancellationToken::new();
        if let Some(program) = resolve_program(state) {
            let cli = zc::ComposioCli::new(program);
            if let Ok(Some(who)) = cli.whoami(&cancel).await {
                let _ = remember_signed_in(state, who.email).await;
            } else {
                let _ = remember_signed_in(state, Some("unknown".to_owned())).await;
            }
        }
    }
    if let Ok(status) = composio::status(state).await {
        state.composio.notify(status);
    }
}

async fn remember_signed_in(state: &AppState, email: Option<String>) -> Outcome<()> {
    let store = state.store.clone();
    blocking(move || {
        store.set_composio_calls(Some("cli"), email.as_deref())?;
        Ok(())
    })
    .await?;
    Ok(())
}

async fn assemble(state: &AppState, known_version: Option<String>) -> Outcome<ComposioCliStatus> {
    let stored = {
        let store = state.store.clone();
        blocking(move || Ok(store.get_composio_config()?)).await?
    };
    let offered = zc::sign_in_offered();
    let program = resolve_program(state);
    let found = program.is_some();
    let (version, version_ok) = if let Some(version) = known_version {
        let ok = zc::version_ok(&version);
        (Some(version), ok)
    } else if let Some(program) = program.clone() {
        let cli = zc::ComposioCli::new(program);
        let cancel = CancellationToken::new();
        match cli.version(&cancel).await {
            Ok(version) => {
                let ok = zc::version_ok(&version);
                (Some(version), ok)
            }
            Err(_) => (None, false),
        }
    } else {
        (None, false)
    };
    let waiting = lock(&state.composio.cli.wait);
    let login_url = waiting.as_ref().map(|wait| wait.login_url.clone());
    let signed_in = stored.cli_email.is_some();
    let phase = if !offered {
        ComposioCliPhase::Unsupported
    } else if lock(&state.composio.cli.install).state.as_deref() == Some("running") {
        ComposioCliPhase::Installing
    } else if waiting.is_some() {
        ComposioCliPhase::Waiting
    } else if !found {
        ComposioCliPhase::Missing
    } else if !version_ok {
        ComposioCliPhase::WrongVersion
    } else if signed_in {
        ComposioCliPhase::SignedIn
    } else {
        ComposioCliPhase::SignedOut
    };
    drop(waiting);
    let calls = match stored.calls_via.as_deref() {
        Some("cli") => ComposioCalls::Cli,
        Some("key") => ComposioCalls::Key,
        _ if stored.api_key_sealed.is_some() => ComposioCalls::Key,
        _ => ComposioCalls::None,
    };
    let key_set = stored.api_key_sealed.is_some();
    let error = if phase == ComposioCliPhase::WrongVersion {
        version.as_deref().map(zc::version_words)
    } else {
        lock(&state.composio.cli.install).error.clone()
    };
    let install_run = lock(&state.composio.cli.install);
    Ok(ComposioCliStatus {
        platform: zc::platform_name().to_owned(),
        offered,
        found,
        version,
        version_ok,
        needed_version: zc::PINNED_CLI_VERSION.to_owned(),
        phase,
        calls,
        key: ComposioKeyState { set: key_set },
        email: stored.cli_email,
        login_url,
        consumer_notice: (calls == ComposioCalls::Cli && key_set)
            .then(|| CONSUMER_NOTICE.to_owned()),
        error,
        install: ComposioCliInstall {
            command: offered.then(|| install_command(state)),
            state: install_run.state.clone(),
            output: install_run.output.clone(),
            error: install_run.error.clone(),
        },
    })
}

pub(crate) fn program_of(state: &AppState) -> Option<PathBuf> {
    resolve_program(state)
}

fn resolve_program(state: &AppState) -> Option<PathBuf> {
    let options = state.composio.cli.options();
    if let Some(program) = options.program {
        return Some(program);
    }
    if !options.search_path {
        return None;
    }
    let home = ["HOME", "USERPROFILE"]
        .iter()
        .find_map(std::env::var_os)
        .map(PathBuf::from);
    zc::locate_composio_cli(home.as_deref())
}

fn install_command(state: &AppState) -> String {
    state
        .composio
        .cli
        .options()
        .install_command
        .unwrap_or_else(|| zc::CLI_INSTALL_COMMAND.to_owned())
}

fn cli_err(error: zc::CliError) -> Failure {
    RpcError::invalid(error.message).into()
}

async fn run_install(command: &str) -> Result<Vec<String>, String> {
    let mut installer = if cfg!(windows) {
        let strict = zerohead_runner::harness::strict_powershell(command);
        let mut powershell = Command::new("powershell");
        powershell.args([
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
            &strict,
        ]);
        powershell
    } else {
        let mut bash = Command::new("bash");
        bash.args(["-o", "pipefail", "-c", command]);
        bash
    };
    // CREATE_NO_WINDOW: the server has no console, so the installer would open one.
    #[cfg(windows)]
    installer.creation_flags(0x0800_0000);
    let mut child = installer
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true)
        .spawn()
        .map_err(|_| "Composio's CLI could not be installed.".to_owned())?;
    let mut lines = Vec::new();
    if let Some(stdout) = child.stdout.take() {
        lines.extend(read_lines(stdout).await);
    }
    if let Some(stderr) = child.stderr.take() {
        lines.extend(read_lines(stderr).await);
    }
    let status = child
        .wait()
        .await
        .map_err(|_| "Composio's CLI could not be installed.".to_owned())?;
    if status.success() {
        Ok(lines)
    } else {
        Err("Composio's CLI could not be installed.".to_owned())
    }
}

async fn read_lines(pipe: impl AsyncRead + Unpin) -> Vec<String> {
    let mut lines = Vec::new();
    let mut reader = BufReader::new(pipe).lines();
    while let Ok(Some(line)) = reader.next_line().await {
        if lines.len() < 200 {
            lines.push(zc::redact_cli(&line));
        }
    }
    lines
}

fn spawn_cli_poller(
    state: AppState,
    company_id: zerohead_core::CompanyId,
    connector_id: ConnectorId,
    toolkit_slug: String,
    account_id: Option<String>,
    prior_active_ids: HashSet<String>,
) {
    let (poll_id, token) = state
        .composio
        .register_poll_public(&company_id, &connector_id);
    tokio::spawn(async move {
        let deadline = std::time::Instant::now() + Duration::from_secs(10 * 60);
        loop {
            if token.is_cancelled() || std::time::Instant::now() >= deadline {
                break;
            }
            tokio::time::sleep(Duration::from_secs(1)).await;
            let Some(program) = resolve_program(&state) else {
                break;
            };
            let cli = zc::ComposioCli::new(program);
            let cancel = CancellationToken::new();
            let Ok(accounts) = cli.accounts(&cancel).await else {
                continue;
            };
            let found = if let Some(ref expected_id) = account_id {
                accounts.into_iter().find(|item| item.id == *expected_id)
            } else {
                accounts.into_iter().find(|item| {
                    item.toolkit_slug.eq_ignore_ascii_case(&toolkit_slug)
                        && composio::map_status(&item.status) == ComposioAccountStatus::Active
                        && !prior_active_ids.contains(&item.id)
                })
            };
            let Some(found) = found else {
                continue;
            };
            let status = composio::map_status(&found.status);
            if status == ComposioAccountStatus::Pending {
                continue;
            }
            let found_id = found.id;
            let store = state.store.clone();
            let cid = company_id.clone();
            let kid = connector_id.clone();
            if let Ok(updated) = blocking(move || {
                let db = store.company(&cid)?;
                Ok(db.update_composio_connector(
                    &kid,
                    ComposioConnectorPatch {
                        account_id: Some(Some(found_id)),
                        account_status: Some(status),
                        ..ComposioConnectorPatch::default()
                    },
                )?)
            })
            .await
            {
                state
                    .engine
                    .publish(&company_id, Event::ConnectorUpdated { connector: updated });
            }
            break;
        }
        state
            .composio
            .clear_poll_public(&company_id, &connector_id, poll_id);
    });
}
