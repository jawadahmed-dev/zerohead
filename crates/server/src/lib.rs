//! The zerohead server: the client protocol over a WebSocket at `/ws`, pairing and health over
//! plain HTTP, the agent tool endpoint at `/mcp`, and the web app at everything else.

mod account;
mod app_gone;
mod app_sign_in;
mod attachments;
mod backup;
mod bot_chats;
mod bot_files;
mod browser;
mod capture;
mod chat;
mod composio;
mod composio_cli;
mod connect;
mod connectors;
mod fs;
mod governance;
mod handoffs;
pub mod harness;
mod http;
mod instance_settings;
mod lenses;
mod live;
mod mcp;
pub mod mcp_bridge;
mod notices;
mod openrouter;
mod operator;
mod personal_skills;
mod push;
mod rpc;
mod skills;
mod slash;
mod standalone_chat;
pub mod telemetry;
mod templates;
mod trackers;
mod triggers;
mod ui_blocks;
pub mod update;
pub mod voice;
mod voice_install;
mod ws;

pub use account::access::FILE as ACCESS_FILE;
pub use account::commands as command_device;
pub use connect::STATUS_SETTING as CONNECT_STATUS_SETTING;
pub use connect::stored as connect_link;
pub use instance_settings::{
    CONTINUE_AFTER_TIME_LIMIT_SETTING, MAX_RUNS_SETTING, MaxRunsOverride, RUN_MINUTES_SETTING,
    RUNS_PER_HOUR_SETTING, RunTimeoutOverride, RunsPerHourOverride, StartupOverride,
};
pub use push::{PushMessage, PushTransport};

use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::path::PathBuf;
use std::sync::Arc;
use std::sync::Mutex as StdMutex;
use std::sync::atomic::AtomicUsize;
use std::time::Duration;

use axum::Router;
use axum::extract::Request;
use axum::http::header::HOST;
use axum::http::uri::Authority;
use axum::middleware::{self, Next};
use axum::routing::{any, get, post};
use tokio::net::TcpListener;
use tokio::sync::Mutex;
use tokio::sync::broadcast;
use tokio::task::JoinHandle;
use tokio_util::sync::CancellationToken;
use zerohead_core::DeviceId;
use zerohead_core::RpcError;
use zerohead_engine::{Engine, EngineConfig, EngineError};
use zerohead_store::{Store, StoreError};

/// Whether this program carries the built web app inside it (the `embedded-web` feature, which
/// only release builds turn on).
pub const EMBEDDED_WEB_APP: bool = cfg!(feature = "embedded-web");

/// How long a pairing code works.
pub const PAIRING_CODE_LIFETIME: Duration = Duration::from_secs(10 * 60);

#[derive(Clone)]
pub struct Config {
    /// The data directory.
    pub home: PathBuf,
    pub bind: IpAddr,
    /// 0 picks a free port.
    pub port: u16,
    /// A folder that holds the built web app. `None` serves the app built into the program (the
    /// `embedded-web` feature, [`EMBEDDED_WEB_APP`]). A placeholder page is served when the folder
    /// has no `index.html`, or for `None` when no app is built in.
    pub web_dir: Option<PathBuf>,
    /// Additional host names accepted by the HTTP and WebSocket endpoints.
    pub allowed_hosts: Vec<String>,
    /// Scheduler settings. `mcp_url` is filled in by the server.
    pub engine: EngineConfig,
    /// Explicit `--max-runs` / `ZEROHEAD_MAX_RUNS` override from the CLI. Wins over any saved
    /// `max_runs` setting in `instance.sqlite` for this process.
    pub max_runs_override: Option<MaxRunsOverride>,
    /// Explicit `--runs-per-hour` / `ZEROHEAD_RUNS_PER_HOUR` override from the CLI. Wins over any
    /// saved `runs_per_hour` setting for this process.
    pub runs_per_hour_override: Option<RunsPerHourOverride>,
    /// Explicit `--run-timeout-s` / `ZEROHEAD_RUN_TIMEOUT_S` override from the CLI, in seconds. Wins
    /// over any saved `run_minutes` setting for this process.
    pub run_timeout_override: Option<RunTimeoutOverride>,
    /// Where push messages go. `None` uses the built-in HTTPS sender, which runs only when a
    /// subscription exists.
    pub push: Option<Arc<dyn PushTransport>>,
    /// The Connect service the app offers to link this computer to when the owner pairs a device
    /// from the app (`ZEROHEAD_CONNECT_URL`). `None`: [`DEFAULT_CONNECT_URL`].
    pub connect_url: Option<String>,
    /// Where agent harnesses are looked for; tests replace the installers.
    pub harness: harness::HarnessOptions,
    /// Checking for and fetching updates (`plan/10`). The default updates nothing.
    pub update: update::UpdateOptions,
    /// Usage statistics (`plan/54`). The default sends nothing.
    pub telemetry: telemetry::TelemetryOptions,
    /// Composio's CLI: a test stand-in, or the defaults (search `PATH`, Composio's installer).
    pub composio_cli: ComposioCliOptions,
}

pub use composio_cli::ComposioCliOptions;

/// Where a computer that is not linked yet signs in when the owner pairs a device from the app.
pub const DEFAULT_CONNECT_URL: &str = "https://connect.zerohead.app";

#[derive(Debug, thiserror::Error)]
pub enum ServerError {
    #[error(transparent)]
    Restore(#[from] zerohead_backup::Error),
    #[error(transparent)]
    Store(#[from] StoreError),
    #[error(transparent)]
    Engine(#[from] EngineError),
    #[error("the client for outside servers could not be set up: {0}")]
    Connectors(String),
    #[error("could not listen on {address}: {source}")]
    Bind {
        address: SocketAddr,
        source: std::io::Error,
    },
}

/// What every request handler can reach.
#[derive(Clone)]
pub(crate) struct AppState {
    pub backup: Arc<backup::Jobs>,
    pub store: Arc<Store>,
    pub engine: Engine,
    /// Devices that were just revoked, so their open connections close.
    pub revoked: broadcast::Sender<DeviceId>,
    pub shutdown: CancellationToken,
    pub allowed_hosts: Arc<std::collections::HashSet<String>>,
    pub port: u16,
    pub unauthenticated_sockets: Arc<AtomicUsize>,
    pub tracker_deliveries: Arc<Mutex<Vec<std::time::Instant>>>,
    pub pairing_failures: Arc<Mutex<PairingFailures>>,
    pub push: Arc<dyn PushTransport>,
    /// Outside servers (connectors) and the key that seals their credentials.
    pub connectors: Arc<connectors::ConnectorRuntime>,
    /// Sign-ins to an app on their way, and the locks that keep them signed in (`plan/52`).
    pub app_sign_ins: Arc<app_sign_in::AppSignIns>,
    /// Composio key changes and Connect Link polling.
    pub composio: Arc<composio::ComposioRuntime>,
    /// The OpenRouter key check and `openrouter.changed`.
    pub openrouter: Arc<openrouter::OpenRouterRuntime>,
    /// Chat-app bridge (`plan/35`, API level 40): Telegram, Slack, WhatsApp.
    pub chat: Arc<chat::ChatRuntime>,
    /// Standalone continuous chat (`plan/42`, API level 42).
    pub standalone_chat: Arc<standalone_chat::StandaloneChatRuntime>,
    pub install_events: broadcast::Sender<zerohead_core::InstallEvent>,
    pub personal_skills: Arc<StdMutex<Option<zerohead_memory::MemoryRepo>>>,
    /// Last usage-limit push per adapter, so one transition notifies once.
    pub usage_notices: Arc<StdMutex<HashMap<String, String>>>,
    /// When each agent's last run-failure push went out, and how many failures it swallowed.
    pub run_failures: Arc<StdMutex<push::FailureLimiter>>,
    /// The same alerts and live statuses for programs on this computer (`notices.listen`).
    pub notices: Arc<notices::Notices>,
    /// Which chat each device shows now. The owner sees there what a push would tell him.
    pub looking: Arc<StdMutex<bot_chats::Looking>>,
    /// zerohead Connect: the link, its sessions and its devices.
    pub connect: Arc<connect::Connect>,
    /// The programs of this computer that are connected now (`app_gone`).
    pub open_apps: app_gone::OpenApps,
    /// The account this server belongs to, its list, and the token of the access file.
    pub account: Arc<account::Account>,
    /// The agent harnesses on this computer.
    pub harnesses: Arc<harness::Harnesses>,
    /// Updating this program: the daily check, the hold, the `update.*` methods.
    pub updates: Arc<update::Updates>,
    pub telemetry: Arc<telemetry::Telemetry>,
    /// Install-wide settings (`max_runs`, `runs_per_hour`, `run_minutes`) and live `instance.settings_changed` broadcasts.
    pub instance_settings: Arc<instance_settings::InstanceSettingsRuntime>,
    /// Ephemeral HMAC key for local `/api/attachments/*` session cookies (`plan/44`).
    pub media_cookie_key: [u8; 32],
    /// In-progress owner photo and video uploads.
    pub uploads: Arc<attachments::AttachmentUploadManager>,
    /// Shared install-level voice transcription runtime (`voice.changed`).
    pub voice: Arc<voice::VoiceRuntime>,
    /// In-progress Quick Capture chunked audio uploads.
    pub captures: Arc<capture::CaptureUploadManager>,
    /// Native managed browser coordinator (`plan/49`, API level 62).
    pub browser: Arc<browser::BrowserRuntime>,
}

pub(crate) struct PairingFailures {
    attempts: std::collections::VecDeque<std::time::Instant>,
    blocked_until: Option<std::time::Instant>,
}

impl PairingFailures {
    fn new() -> Self {
        Self {
            attempts: std::collections::VecDeque::new(),
            blocked_until: None,
        }
    }

    /// Records a failed redemption; `true` means the caller must return 429.
    pub(crate) fn failed(&mut self, now: std::time::Instant) -> bool {
        self.attempts
            .retain(|attempt| now.duration_since(*attempt) < Duration::from_secs(60));
        if self.blocked_until.is_some_and(|until| now < until) {
            return true;
        }
        self.blocked_until = None;
        if self.attempts.len() >= 10 {
            self.blocked_until = Some(now + Duration::from_secs(60));
            return true;
        }
        self.attempts.push_back(now);
        false
    }

    pub(crate) fn succeeded(&mut self) {
        self.attempts.clear();
        self.blocked_until = None;
    }
}

/// A running server.
pub struct Server {
    // The engine's bridge starter keeps only a weak reference. A cycle through AppState
    // would keep SQLite files open after shutdown, preventing a Windows restore.
    bridge_state: Arc<std::sync::OnceLock<AppState>>,
    server_lock: Arc<std::fs::File>,
    address: SocketAddr,
    state: AppState,
    serving: JoinHandle<()>,
    connect: JoinHandle<()>,
    account: JoinHandle<()>,
    updating: JoinHandle<()>,
    sweeping: JoinHandle<()>,
    syncing_composio: JoinHandle<()>,
    refreshing_models: JoinHandle<()>,
    expiring_uploads: JoinHandle<()>,
    expiring_captures: JoinHandle<()>,
    reaping_browsers: JoinHandle<()>,
    chat_bridge: JoinHandle<()>,
    mcp_bridges: Arc<tokio::sync::Mutex<HashMap<IpAddr, mcp_bridge::McpBridge>>>,
}

impl Server {
    /// Opens the data directory, recovers from an unclean stop, starts the scheduler and starts
    /// listening.
    pub async fn start(config: Config) -> Result<Self, ServerError> {
        Self::start_with_limits(config, zerohead_connectors::Limits::default()).await
    }

    /// Like [`Server::start`], with the time and size limits for calls to outside servers.
    /// Tests shorten them.
    pub async fn start_with_limits(
        config: Config,
        connector_limits: zerohead_connectors::Limits,
    ) -> Result<Self, ServerError> {
        let connectors = Arc::new(
            connectors::ConnectorRuntime::new(&config.home, connector_limits)
                .map_err(ServerError::Connectors)?,
        );
        let composio = Arc::new(composio::ComposioRuntime::new());
        Self::start_inner(config, connectors, composio).await
    }

    /// Test-only constructor that points Composio calls at a loopback stand-in server and
    /// sets the Connect Link poll cadence. Only exists behind the `test-composio` feature.
    #[cfg(feature = "test-composio")]
    pub async fn start_with_composio_for_test(
        config: Config,
        connector_limits: zerohead_connectors::Limits,
        composio_base_url: String,
        poll_interval: Duration,
    ) -> Result<Self, ServerError> {
        let connectors = Arc::new(
            connectors::ConnectorRuntime::with_composio_base_url(
                &config.home,
                connector_limits,
                composio_base_url,
            )
            .map_err(ServerError::Connectors)?,
        );
        let composio = Arc::new(composio::ComposioRuntime::with_poll_interval(poll_interval));
        Self::start_inner(config, connectors, composio).await
    }

    #[cfg(feature = "test-composio")]
    pub fn advance_composio_poll_deadline_for_test(&self) {
        self.state.composio.advance_poll_deadline();
    }

    /// Test-only constructor that also shortens the Connect Link poll deadline.
    #[cfg(feature = "test-composio")]
    pub async fn start_with_composio_poll_for_test(
        config: Config,
        connector_limits: zerohead_connectors::Limits,
        composio_base_url: String,
        poll_interval: Duration,
        poll_max: Duration,
    ) -> Result<Self, ServerError> {
        let connectors = Arc::new(
            connectors::ConnectorRuntime::with_composio_base_url(
                &config.home,
                connector_limits,
                composio_base_url,
            )
            .map_err(ServerError::Connectors)?,
        );
        let composio = Arc::new(composio::ComposioRuntime::with_poll_for_test(
            poll_interval,
            poll_max,
        ));
        Self::start_inner(config, connectors, composio).await
    }

    /// The apps zerohead signs in to are at a stand-in on loopback (`<address>/<app>/mcp`), and a
    /// sign-in ends after `ends_after`. Only exists behind the `test-app-sign-in` feature.
    #[cfg(feature = "test-app-sign-in")]
    pub async fn start_with_apps_for_test(
        config: Config,
        connector_limits: zerohead_connectors::Limits,
        address: String,
        ends_after: Duration,
    ) -> Result<Self, ServerError> {
        let connectors = Arc::new(
            connectors::ConnectorRuntime::with_app_standin(&config.home, connector_limits, address)
                .map_err(ServerError::Connectors)?,
        );
        let composio = Arc::new(composio::ComposioRuntime::new());
        let server = Self::start_inner(config, connectors, composio).await?;
        server.state.app_sign_ins.end_after(ends_after);
        Ok(server)
    }

    async fn start_inner(
        config: Config,
        connectors: Arc<connectors::ConnectorRuntime>,
        composio: Arc<composio::ComposioRuntime>,
    ) -> Result<Self, ServerError> {
        composio.cli.configure(config.composio_cli.clone());
        if let Some(path) = config.composio_cli.program.clone() {
            connectors.gateway.set_composio_cli_program(path);
        }
        // The port first: when something else has it, nothing in the data directory is touched.
        let requested = SocketAddr::new(config.bind, config.port);
        let bind_error = |source| ServerError::Bind {
            address: requested,
            source,
        };
        let listener = TcpListener::bind(requested).await.map_err(bind_error)?;
        let address = listener.local_addr().map_err(bind_error)?;
        let mut listener = Some(listener);

        // Binding a different port must not let a second server recover live
        // work. Ordinary Store opens (including CLI readers) need no lock.
        std::fs::create_dir_all(&config.home).map_err(StoreError::Io)?;
        let server_lock = Arc::new(
            std::fs::File::options()
                .create(true)
                .read(true)
                .write(true)
                .truncate(false)
                .open(config.home.join("server.lock"))
                .map_err(StoreError::Io)?,
        );
        server_lock.try_lock().map_err(|error| match error {
            std::fs::TryLockError::WouldBlock => {
                StoreError::Conflict("A server is already using this data directory.".into())
            }
            std::fs::TryLockError::Error(e) => StoreError::Io(e),
        })?;

        // The data directory is this server's from here on, and nothing in it is open yet.
        if let Err(error) = zerohead_backup::sweep(&config.home) {
            tracing::warn!(%error,"could not clear abandoned copies");
        }
        if zerohead_backup::installed(&config.home)
            && config.home.join(".restore-installed/removing").exists()
        {
            zerohead_backup::failed_start(&config.home)?;
        }
        if let Err(error) = zerohead_backup::apply_pending(&config.home) {
            tracing::warn!(%error,"restore could not be installed");
            if zerohead_backup::pending(&config.home) {
                return Err(error.into());
            }
        }
        if zerohead_backup::installed(&config.home) {
            match Self::open_data(
                config.clone(),
                connectors.clone(),
                composio.clone(),
                server_lock.clone(),
                &mut listener,
                address,
            )
            .await
            {
                Ok(server) => return Ok(server),
                Err(error) => {
                    tracing::warn!(%error,"could not start with the saved data; putting the previous data back");
                    zerohead_backup::failed_start(&config.home)?;
                }
            }
        }
        Self::open_data(
            config,
            connectors,
            composio,
            server_lock,
            &mut listener,
            address,
        )
        .await
    }

    async fn open_data(
        config: Config,
        connectors: Arc<connectors::ConnectorRuntime>,
        composio: Arc<composio::ComposioRuntime>,
        server_lock: Arc<std::fs::File>,
        listener: &mut Option<TcpListener>,
        address: SocketAddr,
    ) -> Result<Self, ServerError> {
        let store = Arc::new(Store::open(&config.home)?);
        // Owning server.lock proves that the export from the previous process is over.
        store.release_hold(zerohead_core::HoldReason::Export)?;
        let app_state_slot: Arc<std::sync::OnceLock<AppState>> =
            Arc::new(std::sync::OnceLock::new());
        let mcp_bridges: Arc<tokio::sync::Mutex<HashMap<IpAddr, mcp_bridge::McpBridge>>> =
            Arc::new(tokio::sync::Mutex::new(HashMap::new()));
        let bridge_state = Arc::downgrade(&app_state_slot);
        let bridge_map = mcp_bridges.clone();
        let mcp_bridge_starter: zerohead_engine::McpBridgeStarter = Arc::new(move |mode| {
            let bridge_state = bridge_state.clone();
            let bridge_map = bridge_map.clone();
            Box::pin(async move {
                let state = bridge_state
                    .upgrade()
                    .and_then(|slot| slot.get().cloned())
                    .ok_or_else(|| "server state not initialized yet".to_owned())?;
                let (bind_ip, host_override): (IpAddr, Option<&str>) = match mode {
                    zerohead_core::SandboxMode::Docker => {
                        #[cfg(target_os = "linux")]
                        {
                            let gw = tokio::task::spawn_blocking(|| {
                                zerohead_runner::env::inspect_docker_bridge_gateway("docker")
                            })
                            .await
                            .map_err(|e| format!("docker bridge inspect join error: {e}"))?
                            .map_err(|e| e.to_string())?;
                            let ip: IpAddr = gw
                                .parse()
                                .map_err(|e| format!("invalid docker bridge IP `{gw}`: {e}"))?;
                            if ip.is_unspecified() {
                                return Err(
                                    "refusing to bind MCP bridge to unspecified address".to_owned()
                                );
                            }
                            (ip, Some("host.docker.internal"))
                        }
                        #[cfg(not(target_os = "linux"))]
                        {
                            (
                                IpAddr::V4(Ipv4Addr::LOCALHOST),
                                Some("host.docker.internal"),
                            )
                        }
                    }
                    zerohead_core::SandboxMode::Ssh => (IpAddr::V4(Ipv4Addr::LOCALHOST), None),
                    zerohead_core::SandboxMode::Local => {
                        return Err("local mode does not use MCP bridge".to_owned());
                    }
                };
                let mut guard = bridge_map.lock().await;
                if let std::collections::hash_map::Entry::Vacant(entry) = guard.entry(bind_ip) {
                    let bridge = mcp_bridge::McpBridge::start(bind_ip, state)
                        .await
                        .map_err(|e| e.to_string())?;
                    entry.insert(bridge);
                }
                let bridge = guard.get(&bind_ip).expect("just inserted");
                Ok(zerohead_engine::SandboxMcpEndpoint {
                    url: bridge.mcp_url(host_override),
                    local_port: bridge.addr().port(),
                })
            })
        });
        let (effective_max_runs, max_runs_source) = instance_settings::resolve_startup_max_runs(
            &store,
            config.max_runs_override,
            config.engine.max_runs,
        )?;
        let (effective_runs_per_hour, runs_per_hour_source) =
            instance_settings::resolve_startup_runs_per_hour(
                &store,
                config.runs_per_hour_override,
                config.engine.runs_per_hour,
            )?;
        let (run_timeout, run_minutes_source) = instance_settings::resolve_startup_run_timeout(
            &store,
            config.run_timeout_override,
            config.engine.run_timeout,
        )?;
        let continue_after_time_limit = instance_settings::resolve_startup_continue(
            &store,
            config.engine.continue_after_time_limit,
        )?;
        let (install_events, _) = broadcast::channel(1024);
        let harnesses = Arc::new(harness::Harnesses::new(
            store.clone(),
            config.harness.clone(),
        ));
        let engine_config = EngineConfig {
            max_runs: effective_max_runs,
            runs_per_hour: effective_runs_per_hour,
            run_timeout,
            continue_after_time_limit,
            harness_commands: Some({
                let harnesses = harnesses.clone();
                let events = install_events.clone();
                Arc::new(move |kind, names| harnesses.observe_commands(kind, names, &events))
            }),
            harness_command_prompt: Some({
                let harnesses = harnesses.clone();
                Arc::new(move |kind, name| harnesses.command_prompt(kind, name).ok())
            }),
            mcp_url: Some(format!("http://{}/mcp", local_address(address))),
            mcp_bridge: Some(mcp_bridge_starter),
            openrouter_key: openrouter::key_source(store.clone(), connectors.clone()),
            ..config.engine
        };
        let instance_settings = Arc::new(instance_settings::InstanceSettingsRuntime::new(
            max_runs_source,
            runs_per_hour_source,
            run_minutes_source,
        ));
        let chat_mcp_url = engine_config.mcp_url.clone();
        let engine = Engine::new(store.clone(), engine_config);
        engine.set_time_zones(zerohead_engine::time_zone::TimeZones::load(&store)?);
        store.recover_orphaned_operators()?;
        engine.recover()?;
        zerohead_browser::page::recover(store.root());
        // Orphaned runs are failed by now, and nothing runs yet.
        engine.prepare_bot_chats()?;
        for company in store.list_companies()? {
            if ui_blocks::page::sweep(&store, &company.id).is_err() {
                tracing::warn!(company = %company.id,"could not check unfinished pages");
            }
            if !matches!(bot_chats::remove_chat_files(&store, &company.id), Ok(true)) {
                tracing::warn!(company = %company.id, "could not finish removing cleared chat files");
            }
        }
        store.recover_orphaned_standalone_chats()?;
        let events = engine.subscribe();
        let live_events = engine.subscribe();

        let shutdown = CancellationToken::new();
        let updates = update::Updates::new(
            store.clone(),
            engine.clone(),
            harnesses.clone(),
            config.update,
            shutdown.clone(),
        )
        .await;
        // A server that just updated starts no run until the update says it is done. Decided
        // before the scheduler starts, so not even the first pass can claim a wakeup.
        let on_trial = updates.on_start()?;
        let push = config
            .push
            .clone()
            .unwrap_or_else(|| Arc::new(push::UreqPush) as Arc<dyn PushTransport>);

        let openrouter =
            Arc::new(openrouter::OpenRouterRuntime::new().map_err(ServerError::Connectors)?);
        let chat = Arc::new(chat::ChatRuntime::new());

        let standalone_chat = Arc::new(standalone_chat::StandaloneChatRuntime::new(
            chat_mcp_url,
            run_timeout,
            install_events.clone(),
        ));
        let browser_config = store.get_browser_config()?;
        let browser = Arc::new(browser::BrowserRuntime::new(
            config.home.clone(),
            browser_config,
        ));
        let connect_store = store.clone();
        let account = Arc::new(account::Account::open(&store)?);
        let state = AppState {
            backup: Arc::default(),
            store,
            engine,
            revoked: broadcast::channel(16).0,
            shutdown,
            push,
            connectors,
            app_sign_ins: Arc::new(app_sign_in::AppSignIns::new()),
            composio,
            openrouter,
            chat,
            standalone_chat,
            install_events,
            personal_skills: Arc::new(StdMutex::new(None)),
            usage_notices: Arc::new(StdMutex::new(HashMap::new())),
            run_failures: Arc::new(StdMutex::new(push::FailureLimiter::default())),
            notices: Arc::default(),
            looking: Default::default(),
            allowed_hosts: Arc::new(
                config
                    .allowed_hosts
                    .iter()
                    .map(|host| host.trim().trim_matches(['[', ']']).to_ascii_lowercase())
                    .filter(|host| !host.is_empty())
                    .collect(),
            ),
            port: address.port(),
            unauthenticated_sockets: Arc::new(AtomicUsize::new(0)),
            tracker_deliveries: Default::default(),
            pairing_failures: Arc::new(Mutex::new(PairingFailures::new())),
            connect: Arc::new(connect::Connect::new(
                config.home.clone(),
                connect_store,
                config
                    .connect_url
                    .clone()
                    .unwrap_or_else(|| DEFAULT_CONNECT_URL.to_owned()),
            )),
            open_apps: Default::default(),
            account,
            harnesses,
            updates: updates.clone(),
            telemetry: Arc::new(telemetry::Telemetry::new(config.telemetry)),
            instance_settings,
            media_cookie_key: attachments::new_media_cookie_key(),
            uploads: Arc::new(attachments::AttachmentUploadManager::new()),
            voice: Arc::new(voice::VoiceRuntime::new()),
            captures: Arc::new(capture::CaptureUploadManager::new()),
            browser,
        };
        // Finish every fallible step before spawning a scheduler or exposing the socket.
        state
            .account
            .access
            .write(
                &config.home,
                &format!("http://{}", local_address(address)),
                &state.store.server_identity()?.server_id,
            )
            .map_err(StoreError::Io)?;
        zerohead_backup::accept_start(&config.home)?;
        let listener = listener.take().expect("socket moves only on success");
        let _ = app_state_slot.set(state.clone());
        let upload_store = state.store.clone();
        match tokio::task::spawn_blocking(move || {
            voice::sweep_orphaned_tmp_files(upload_store.root());
            attachments::sweep_orphaned_uploads(&upload_store)
        })
        .await
        {
            Ok(Ok(())) => {}
            Ok(Err(error)) => tracing::warn!(%error, "could not sweep abandoned uploads"),
            Err(error) => tracing::warn!(%error, "upload startup sweep failed"),
        }
        let expiring_uploads = tokio::spawn(attachments::expire_uploads(
            state.uploads.clone(),
            state.shutdown.clone(),
        ));
        let expiring_captures = tokio::spawn(capture::expire_captures(
            state.captures.clone(),
            state.shutdown.clone(),
        ));
        let reaping_browsers = {
            let browser = state.browser.clone();
            let stop = state.shutdown.clone();
            tokio::spawn(async move {
                let mut ticker = tokio::time::interval(Duration::from_secs(15));
                ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
                let following = browser.follow_changed_tabs();
                tokio::pin!(following);
                loop {
                    tokio::select! {
                        () = stop.cancelled() => break,
                        () = &mut following => break,
                        _ = ticker.tick() => {
                            let stopped = browser.reap_idle_sessions().await;
                            for company_id in stopped {
                                tracing::info!(company_id = %company_id, "auto-stopped idle managed browser session");
                            }
                        }
                    }
                }
            })
        };
        let updating = tokio::spawn(update::supervise(updates, on_trial));
        tokio::spawn(telemetry::send_daily(state.clone()));
        tokio::spawn(app_gone::watch(state.clone()));
        let sweeping = tokio::spawn(sweep_archive(state.engine.clone(), state.shutdown.clone()));
        let syncing_composio = tokio::spawn(composio::sync_accounts(state.clone()));
        let refreshing_models = tokio::spawn(refresh_models_daily(state.clone()));
        let chat_bridge = chat::spawn(state.clone());
        let push_state = state.clone();
        tokio::spawn(async move { push::listen(push_state, events).await });
        let live_state = state.clone();
        tokio::spawn(async move { live::listen(live_state, live_events).await });
        let connect = tokio::spawn(connect::supervise(state.clone()));
        let account = tokio::spawn(account::keep_in_step(state.clone()));
        if state.account.has_list() {
            // This computer may have been off when somebody took it out of the account, or moved
            // its agents. An outage never holds them longer than this.
            let state = state.clone();
            tokio::spawn(async move {
                tokio::select! {
                    // Nothing may start once the server stops.
                    biased;
                    () = state.shutdown.cancelled() => {}
                    () = state.account.first_look(account::FIRST_LOOK_LIMIT) => state.engine.start(),
                }
            });
        } else {
            state.engine.start();
        }
        let app = router(state.clone(), config.web_dir.as_deref());
        let stop = state.shutdown.clone();
        let serving_lock = server_lock.clone();
        let serving = tokio::spawn(async move {
            let _lock = serving_lock;
            let serve = axum::serve(listener, app).with_graceful_shutdown(stop.cancelled_owned());
            if let Err(error) = serve.await {
                tracing::error!(%error, "the server stopped");
            }
        });
        if let Err(error) = zerohead_backup::completed_start(&config.home) {
            tracing::warn!(%error, "could not remove the previous data after restore");
        }
        Ok(Self {
            bridge_state: app_state_slot,
            server_lock,
            address,
            state,
            serving,
            connect,
            account,
            updating,
            sweeping,
            syncing_composio,
            refreshing_models,
            expiring_uploads,
            expiring_captures,
            reaping_browsers,
            chat_bridge,
            mcp_bridges,
        })
    }

    /// The address the server listens on.
    /// Sends OpenRouter key checks to a stand-in on loopback (`http://` only). Tests only.
    #[cfg(feature = "test-openrouter")]
    pub fn point_openrouter_at(&self, base_url: &str) -> Result<(), String> {
        let url = url::Url::parse(base_url).map_err(|e| e.to_string())?;
        let loopback = match url.host() {
            Some(url::Host::Domain(host)) => host == "localhost",
            Some(url::Host::Ipv4(ip)) => ip.is_loopback(),
            Some(url::Host::Ipv6(ip)) => ip.is_loopback(),
            None => false,
        };
        if url.scheme() != "http" || !loopback {
            return Err("the OpenRouter stand-in must be a loopback http:// address".into());
        }
        self.state.openrouter.point_at(base_url.to_owned())
    }

    /// Points the Telegram Bot API client at a loopback stand-in server. Tests only.
    #[cfg(feature = "test-chat")]
    pub fn point_telegram_at(&self, base_url: &str, poll_timeout_s: u64) {
        self.state
            .chat
            .point_telegram_at(base_url.to_owned(), poll_timeout_s);
    }

    /// Points the Slack API client at a loopback stand-in server. Tests only.
    #[cfg(feature = "test-chat")]
    pub fn point_slack_at(&self, base_url: &str) {
        self.state.chat.point_slack_at(base_url.to_owned());
    }

    /// Points the WhatsApp Cloud API client at a loopback stand-in server. Tests only.
    #[cfg(feature = "test-chat")]
    pub fn point_whatsapp_at(&self, base_url: &str) {
        self.state.chat.point_whatsapp_at(base_url.to_owned());
    }

    /// Points the voice transcription API client at a loopback stand-in server. Tests only.
    #[cfg(feature = "test-chat")]
    pub fn point_voice_api_at(&self, base_url: &str) {
        self.state.chat.point_voice_api_at(base_url.to_owned());
        self.state.voice.point_api_at(base_url.to_owned());
    }

    /// Points the voice installer model/release endpoints at a loopback stand-in server. Tests only.
    #[cfg(feature = "test-chat")]
    pub fn point_voice_install_at(&self, model_base_url: &str, github_releases_url: &str) {
        self.state.voice.point_install_at(voice::InstallUrls {
            model_base_url: model_base_url.to_owned(),
            github_releases_url: github_releases_url.to_owned(),
            allow_insecure_http: true,
        });
    }

    /// Delivers a simulated Connect-relayed WhatsApp webhook payload. Tests only.
    #[cfg(feature = "test-chat")]
    pub async fn deliver_whatsapp_hook_for_test(
        &self,
        raw_body: &[u8],
        signature_header: Option<&str>,
    ) -> bool {
        chat::maybe_handle_whatsapp_hook(
            &self.state,
            zerohead_core::now_ms(),
            raw_body,
            signature_header,
        )
        .await
            != chat::WhatsappHook::NotOurs
    }

    #[cfg(feature = "test-chat")]
    pub async fn deliver_whatsapp_hook_at_for_test(
        &self,
        received_at_ms: i64,
        raw_body: &[u8],
        signature_header: Option<&str>,
    ) -> bool {
        chat::maybe_handle_whatsapp_hook(&self.state, received_at_ms, raw_body, signature_header)
            .await
            != chat::WhatsappHook::NotOurs
    }

    /// Drops wake-ups that waited more than a week for the OpenRouter key, as saving a key does
    /// with the time it is saved. Returns how many.
    pub fn drop_stale_openrouter_wakeups(&self, now: i64) -> Result<usize, StoreError> {
        openrouter::drop_stale_wakeups(&self.state.store, now)
    }

    pub fn address(&self) -> SocketAddr {
        self.address
    }

    /// The address a program on this machine reaches the server at.
    pub fn local_address(&self) -> SocketAddr {
        local_address(self.address)
    }

    pub fn store(&self) -> &Arc<Store> {
        &self.state.store
    }

    /// The agent harnesses of this server, as `harness.*` and `zerohead harness` use them.
    pub fn harnesses(&self) -> &Arc<harness::Harnesses> {
        &self.state.harnesses
    }

    pub fn engine(&self) -> &Engine {
        &self.state.engine
    }

    /// Starts a dedicated MCP-only listener on `bind_ip:0` for sandboxed runs (`plan/34` §4.3).
    pub async fn start_mcp_bridge(
        &self,
        bind_ip: IpAddr,
    ) -> Result<mcp_bridge::McpBridge, ServerError> {
        mcp_bridge::McpBridge::start(bind_ip, self.state.clone()).await
    }

    /// Sends `count` `connect.changed` events at once, more than a connection can hold, to test
    /// that falling behind them does not close it.
    #[doc(hidden)]
    pub fn flood_connect_status_for_tests(&self, count: usize) {
        self.state.connect.flood_status_for_tests(count);
    }

    /// How often the server has read the Connect refusals (for tests: none while not linked).
    #[doc(hidden)]
    pub fn connect_refusal_reads(&self) -> usize {
        self.state
            .connect
            .refusal_reads
            .load(std::sync::atomic::Ordering::Relaxed)
    }

    /// Attaches a mock/external CDP WebSocket session to a company's managed browser runtime
    /// with a custom [`zerohead_browser::HostResolver`]. Tests only.
    #[doc(hidden)]
    pub async fn attach_browser_cdp_session_for_tests(
        &self,
        company_id: &zerohead_core::CompanyId,
        ws_url: &str,
        policy: zerohead_core::BrowserPolicy,
        resolver: Arc<dyn zerohead_browser::HostResolver>,
    ) -> Result<Arc<zerohead_browser::BrowserSession>, zerohead_browser::BrowserError> {
        self.state
            .browser
            .attach_cdp_session_with_resolver(company_id, ws_url, policy, resolver)
            .await
    }

    /// Stops listening, closes client connections, cancels every run and waits for all of it.
    pub async fn shutdown(self) {
        account::access::remove(&self.state.connect.home);
        self.state.shutdown.cancel();
        self.state.backup.shutdown().await;
        self.state.voice.cancel_active_install();
        self.state.captures.shutdown();
        self.state.standalone_chat.cancel_all();
        let _ = self.serving.await;
        // Closes the relay connection and every Connect session.
        let _ = self.connect.await;
        let _ = self.account.await;
        let _ = self.updating.await;
        let _ = self.sweeping.await;
        let _ = self.syncing_composio.await;
        let _ = self.refreshing_models.await;
        let _ = self.expiring_uploads.await;
        let _ = self.expiring_captures.await;
        let _ = self.reaping_browsers.await;
        self.state.browser.shutdown().await;
        if !self
            .state
            .captures
            .wait_drained(Duration::from_secs(8))
            .await
        {
            tracing::warn!(
                remaining = self.state.captures.in_flight_count(),
                "timed out waiting for in-flight voice transcriptions to drain"
            );
        }
        let _ = self.chat_bridge.await;
        let bridges: Vec<_> = self
            .mcp_bridges
            .lock()
            .await
            .drain()
            .map(|(_, b)| b)
            .collect();
        for bridge in bridges {
            bridge.stop().await;
        }
        self.state.engine.shutdown().await;
        self.state
            .standalone_chat
            .shutdown(Duration::from_secs(10))
            .await;
        drop(self.bridge_state);
        drop(self.state);
        // Given back here and not only by closing the file: a program that is just starting has a
        // copy of it for a moment, and the next server would be refused.
        if let Err(error) = self.server_lock.unlock() {
            tracing::warn!(%error, "could not give the data directory's lock back");
        }
    }
}

/// How often connected harnesses and OpenRouter refresh their cached model catalogs (`plan/30`).
const MODEL_REFRESH_EVERY_MS: i64 = 24 * 60 * 60 * 1000;
/// How often the background loop wakes to check cached `fetched_at` timestamps. Checking hourly
/// instead of sleeping a raw 24h monotonic interval ensures laptops and restarts still refresh daily.
const MODEL_REFRESH_CHECK_EVERY: Duration = Duration::from_secs(60 * 60);
/// Up to 30 minutes of jitter added to the 24h staleness threshold so restarts don't stampede.
const MODEL_REFRESH_JITTER_MS: i64 = 30 * 60 * 1000;

fn catalog_needs_refresh(store: &Store, catalog_key: &str, now_ms: i64, jitter_ms: i64) -> bool {
    match store.model_catalog(catalog_key) {
        Ok(Some(row)) => {
            now_ms.saturating_sub(row.fetched_at) >= MODEL_REFRESH_EVERY_MS + jitter_ms
        }
        Ok(None) => true,
        Err(_) => false,
    }
}

fn jitter_for_catalog(seed: i64, catalog_key: &str) -> i64 {
    let mut h: u64 = seed as u64;
    for b in catalog_key.as_bytes() {
        h = h
            .wrapping_mul(1_099_511_628_211)
            .wrapping_add(u64::from(*b));
    }
    (h % (MODEL_REFRESH_JITTER_MS as u64)) as i64
}

/// Checks cached `fetched_at` timestamps every hour while `zerohead serve` runs and refreshes
/// connected harnesses and OpenRouter (when a key is set) once their cached catalog is at least
/// 24 hours (+ jitter) old, skipping whenever an update hold is active and cancelling cleanly on
/// shutdown.
async fn refresh_models_daily(state: AppState) {
    let seed = zerohead_core::now_ms();
    let first = tokio::time::Instant::now() + MODEL_REFRESH_CHECK_EVERY;
    let mut every = tokio::time::interval_at(first, MODEL_REFRESH_CHECK_EVERY);
    every.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        tokio::select! {
            _ = every.tick() => {}
            () = state.shutdown.cancelled() => return,
        }
        if state.harnesses.is_held() {
            continue;
        }
        let now = zerohead_core::now_ms();
        for kind in zerohead_runner::harness::HARNESSES {
            if state.shutdown.is_cancelled() || state.harnesses.is_held() {
                break;
            }
            let connected = state
                .store
                .harness_connection(kind)
                .ok()
                .flatten()
                .is_some();
            if !connected {
                continue;
            }
            let key = zerohead_core::enum_str(&kind);
            if !catalog_needs_refresh(&state.store, &key, now, jitter_for_catalog(seed, &key)) {
                continue;
            }
            tokio::select! {
                biased;
                () = state.shutdown.cancelled() => return,
                _ = state.harnesses.refresh_models(kind, Some(&state.engine)) => {}
            }
        }
        if state.shutdown.is_cancelled() || state.harnesses.is_held() {
            continue;
        }
        let has_openrouter_key = state
            .store
            .get_openrouter_config()
            .ok()
            .is_some_and(|c| c.api_key_sealed.is_some());
        if has_openrouter_key
            && catalog_needs_refresh(
                &state.store,
                "openrouter",
                now,
                jitter_for_catalog(seed, "openrouter"),
            )
        {
            let cancel = state.shutdown.child_token();
            tokio::select! {
                biased;
                () = state.shutdown.cancelled() => return,
                _ = openrouter::refresh_models(&state, &cancel) => {}
            }
        }
    }
}

/// How often the archive is swept for agents to delete (`plan/12` §6).
const SWEEP_EVERY: Duration = Duration::from_secs(60 * 60);

/// Deletes agents archived 30 days ago or more: once at start, then every hour, until shutdown.
/// It only deletes; it starts and wakes nothing.
async fn sweep_archive(engine: Engine, shutdown: CancellationToken) {
    let mut every = tokio::time::interval(SWEEP_EVERY);
    every.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        tokio::select! {
            _ = every.tick() => {}
            () = shutdown.cancelled() => return,
        }
        let engine = engine.clone();
        let swept = tokio::task::spawn_blocking(move || {
            let now = zerohead_core::now_ms();
            let count = engine.sweep_archived_at(now);
            engine.sweep_worktrees(now);
            count
        })
        .await;
        match swept {
            Ok(Ok(0)) => {}
            Ok(Ok(count)) => tracing::info!(count, "deleted agents archived 30 days ago"),
            Ok(Err(error)) => tracing::error!(%error, "could not sweep the archive"),
            Err(error) => tracing::error!(%error, "the archive sweep stopped"),
        }
    }
}

/// This server's version and levels, as `auth.login` and `connect.status` report them. The
/// levels are `zerohead_core::API_LEVEL` and `MIN_APP_LEVEL`; their comments say when each goes up.
pub(crate) fn server_info() -> zerohead_core::ServerInfo {
    zerohead_core::ServerInfo::current(zerohead_core::version())
}

/// A server bound to every interface is reached through loopback.
fn local_address(address: SocketAddr) -> SocketAddr {
    let ip = match address.ip() {
        IpAddr::V4(ip) if ip.is_unspecified() => IpAddr::V4(Ipv4Addr::LOCALHOST),
        IpAddr::V6(ip) if ip.is_unspecified() => IpAddr::V6(Ipv6Addr::LOCALHOST),
        ip => ip,
    };
    SocketAddr::new(ip, address.port())
}

fn router(state: AppState, web_dir: Option<&std::path::Path>) -> Router {
    let api = Router::new()
        .route(
            "/api/webhooks/trackers/{webhook_token}",
            post(http::tracker_webhook).layer(axum::extract::DefaultBodyLimit::max(256 * 1024)),
        )
        .route("/api/health", get(http::health))
        .route("/api/pair", post(http::pair))
        .route(
            zerohead_connectors::LOOPBACK_RETURN_PATH,
            get(app_sign_in::return_route),
        )
        .route("/api/attachments/session", post(attachments::post_session))
        .route(
            "/api/attachments/company/{company_id}/{attachment_id}",
            get(attachments::get_company_attachment),
        )
        .route(
            "/api/attachments/chat/{chat_id}/{attachment_id}",
            get(attachments::get_chat_attachment),
        );
    #[cfg(feature = "test-composio")]
    let api = api.route("/api/test/composio_hook", post(triggers::test_hook_route));
    let api = api
        .route("/api/{*rest}", any(http::not_found))
        .route("/ws", get(ws::upgrade))
        .route("/mcp", post(mcp::handle))
        .with_state(state.clone());
    http::with_web_app(api, web_dir).layer(middleware::from_fn_with_state(state, check_host_origin))
}

async fn check_host_origin(
    axum::extract::State(state): axum::extract::State<AppState>,
    request: Request,
    next: Next,
) -> axum::response::Response {
    let host_count = request.headers().get_all(HOST).iter().count();
    if host_count > 1 {
        return http::error(RpcError::invalid(
            "a request must have exactly one Host header",
        ));
    }
    let host_ok = request
        .headers()
        .get(HOST)
        .and_then(|value| value.to_str().ok())
        .is_some_and(|host| authority_allowed(host, state.port, &state.allowed_hosts, true));
    let origin_ok = request
        .headers()
        .get(axum::http::header::ORIGIN)
        .is_none_or(|origin| {
            let Ok(origin) = origin.to_str() else {
                return false;
            };
            let Some((scheme, authority)) = origin.split_once("://") else {
                return false;
            };
            matches!(scheme, "http" | "https")
                && authority_allowed(
                    authority.trim_end_matches('/'),
                    state.port,
                    &state.allowed_hosts,
                    false,
                )
        });
    if !host_ok || !origin_ok {
        return http::error(RpcError::forbidden("host or origin is not allowed"));
    }
    next.run(request).await
}

/// Whether `value` is an allowed `Host` or `Origin` authority.
///
/// A `Host` with no port is accepted only when the server listens on 80 or 443. Browsers omit
/// the port on those two defaults and send it for every other port.
fn authority_allowed(
    value: &str,
    server_port: u16,
    allowed_hosts: &std::collections::HashSet<String>,
    require_server_port: bool,
) -> bool {
    let Ok(authority) = value.parse::<Authority>() else {
        return false;
    };
    if require_server_port && !host_port_matches(&authority, server_port) {
        return false;
    }
    let host = authority
        .host()
        .trim_matches(['[', ']'])
        .to_ascii_lowercase();
    host == "localhost" || host == "127.0.0.1" || host == "::1" || allowed_hosts.contains(&host)
}

fn host_port_matches(authority: &Authority, server_port: u16) -> bool {
    match authority.port_u16() {
        Some(port) => port == server_port,
        None => server_port == 80 || server_port == 443,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pairing_failures_lock_out_then_clear_after_a_minute_or_success() {
        let start = std::time::Instant::now();
        let mut failures = PairingFailures::new();
        for n in 0..10 {
            assert!(!failures.failed(start + Duration::from_secs(n)));
        }
        assert!(failures.failed(start + Duration::from_secs(10)));
        assert!(failures.failed(start + Duration::from_secs(20)));
        assert!(!failures.failed(start + Duration::from_secs(70)));

        failures.succeeded();
        assert!(!failures.failed(start + Duration::from_secs(71)));
    }

    #[test]
    fn an_omitted_host_port_is_allowed_only_on_80_and_443() {
        let allowed = std::collections::HashSet::from(["desk.example".to_owned()]);
        let cases = [
            ("localhost", 80, true),
            ("localhost", 443, true),
            ("localhost", 4747, false),
            ("localhost:4747", 4747, true),
            ("localhost:80", 4747, false),
            ("localhost:80", 80, true),
            ("[::1]", 443, true),
            ("[::1]", 4747, false),
            ("[::1]:4747", 4747, true),
            ("127.0.0.1", 80, true),
            ("127.0.0.1:4747", 4747, true),
            ("desk.example:4747", 4747, true),
            ("evil.example:4747", 4747, false),
            ("localhost.", 80, false),
            ("127.1:80", 80, false),
        ];
        for (host, port, expect) in cases {
            assert_eq!(
                authority_allowed(host, port, &allowed, true),
                expect,
                "{host} on {port}"
            );
        }
        assert!(
            !authority_allowed("https://localhost", 4747, &allowed, true),
            "a scheme is not a host"
        );
        assert!(authority_allowed("desk.example", 9, &allowed, false));
    }

    #[test]
    fn a_wildcard_bind_is_reached_through_loopback() {
        let cases = [
            ("0.0.0.0:4747", "127.0.0.1:4747"),
            ("[::]:4747", "[::1]:4747"),
            ("127.0.0.1:80", "127.0.0.1:80"),
            ("192.168.1.5:4747", "192.168.1.5:4747"),
        ];
        for (bound, reached) in cases {
            let bound: SocketAddr = bound.parse().unwrap();
            assert_eq!(local_address(bound).to_string(), reached);
        }
    }
}
