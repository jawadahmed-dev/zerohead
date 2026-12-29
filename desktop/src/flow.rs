//! Every start, and removing: what the app does step by step, and what it asks the person
//! (`plan/55` §3, §4 and §7).

use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::sync::atomic::Ordering;
use std::time::Duration;

use tauri::{AppHandle, Manager as _, State, WebviewWindow};
use tokio::sync::{oneshot, watch};

use crate::app::{self, Desk, desk};
use crate::look::{Found, look, program_for_pairing};
use crate::notices::Summary;
use crate::program::{Failure, Program, Status};
use crate::server::{self, SignIn};
use crate::store::Credential;
use crate::view::{self, At, StepState, View};
use crate::{git, notify, tray, updates, window};

/// How long a service may take to answer after it was started.
const PATIENCE: u32 = 30;
/// A start that is over sooner shows no page of its own.
const QUICK: Duration = Duration::from_millis(900);
/// After this a step says that it is still at work.
const SLOW: Duration = Duration::from_secs(12);
const GIT_CHECK: Duration = Duration::from_secs(6);

/// The answer the app gives itself when removing takes the place of another question.
const ASIDE: &str = "aside";

/// What the setup page shows, and the question it waits for.
pub struct Ui {
    view: watch::Sender<(u64, View)>,
    answer: Mutex<Option<oneshot::Sender<Answer>>>,
}

struct Answer {
    id: String,
    value: String,
}

impl Default for Ui {
    fn default() -> Self {
        Self {
            view: watch::Sender::new((0, View::default())),
            answer: Mutex::default(),
        }
    }
}

impl Ui {
    fn put(&self, view: &View) {
        self.view.send_modify(|now| {
            now.0 += 1;
            now.1.clone_from(view);
        });
    }

    /// Takes an answer only while it is asked for, and only one the page offers.
    fn answered(&self, id: &str, value: String) {
        let offered = self.view.borrow().1.actions.iter().any(|a| a.id == id);
        if (offered || id == "closed" || id == ASIDE)
            && let Some(answer) = self.answer.lock().unwrap().take()
        {
            let _ = answer.send(Answer {
                id: id.to_owned(),
                value,
            });
        }
    }
}

/// The page's view, as soon as it is another one than `seen`.
#[tauri::command]
pub async fn setup_view(
    seen: u64,
    window: WebviewWindow,
    desk: State<'_, Desk>,
) -> Result<(u64, View), ()> {
    if window.label() != window::SETUP {
        return Err(());
    }
    let mut views = desk.ui.view.subscribe();
    let view = views.wait_for(|(number, _)| *number != seen).await;
    view.map(|view| view.clone()).map_err(|_| ())
}

#[tauri::command]
pub fn setup_act(
    id: &str,
    value: String,
    window: WebviewWindow,
    desk: State<'_, Desk>,
) -> Result<(), ()> {
    if window.label() != window::SETUP || id == "closed" || id == ASIDE {
        return Err(());
    }
    desk.ui.answered(id, value);
    Ok(())
}

/// The person closed the setup page.
pub fn closed(app: &AppHandle) {
    let state = desk(app);
    if state.ui.answer.lock().unwrap().is_some() {
        state.ui.answered("closed", String::new());
    } else if app.get_webview_window(window::MAIN).is_none() {
        // A step is on its way. What it does to the service ends by itself.
        app::quit(app);
    }
}

/// Why a flow ends before its end.
enum Stop {
    /// The person ends the app.
    Quit,
    /// The app stays in the tray, and the person comes back to it.
    Later,
    /// From the start once more, because the person asked for it.
    Again,
    /// The person wants to remove zerohead instead.
    Aside,
}

struct Flow {
    app: AppHandle,
    view: View,
    /// At login nobody is asked anything.
    quiet: bool,
    /// The service was asked to start and did not answer, and the person wants another try.
    repair: bool,
}

/// zerohead, found and answering.
struct Server {
    address: String,
    /// `None` for one this app did not install.
    own: Option<Status>,
    /// It was installed just now on a computer without its data, so no agent can be working.
    fresh: bool,
}

pub async fn start(app: AppHandle, quiet: bool, screen: Option<String>) {
    let state = desk(&app);
    let Ok(_one) = state.busy.try_lock() else {
        window::show_setup(&app);
        return;
    };
    let first = !state.store.settings().login_set;
    let mut flow = Flow {
        app: app.clone(),
        view: View::starting(first),
        quiet,
        repair: false,
    };
    flow.put();
    if !quiet {
        let slow = app.clone();
        // The first start has a page at once. A later one only when it takes a while.
        let wait = if first { Duration::ZERO } else { QUICK };
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(wait).await;
            if desk(&slow).busy.try_lock().is_err() {
                let _ = window::open_setup(&slow);
            }
        });
        if updates::waits(&app) {
            flow.view = View {
                title: "Updating this app".into(),
                ..View::default()
            };
            flow.put();
            updates::install_waiting(&app).await;
        }
    }
    loop {
        flow.view = View::starting(first);
        match flow.run().await {
            Ok(()) => break,
            Err(Stop::Again) => {}
            Err(Stop::Aside) => return,
            Err(Stop::Quit) => {
                app::quit(&app);
                return;
            }
            Err(Stop::Later) => {
                window::close_setup(&app);
                let words = if state.signed_out.load(Ordering::SeqCst) {
                    "Signed out"
                } else {
                    "zerohead has not started. Open it to see why"
                };
                tray::say(&app, &Summary::plain(words));
                if !state.tray.load(Ordering::SeqCst) {
                    app::quit(&app);
                }
                return;
            }
        }
    }
    if first {
        // On by default. After this only the person changes it. Without a tray there would be
        // nothing to see and nothing to end.
        if state.tray.load(Ordering::SeqCst) {
            app::set_starts_at_login(&app, true);
        }
        state.store.change(|settings| settings.login_set = true);
    }
    notify::allow();
    app::listen(&app);
    if quiet {
        window::close_setup(&app);
        return;
    }
    let screen = screen.unwrap_or_else(|| "/".into());
    if let Err(error) = window::open_main(&app, &screen) {
        let failure = Failure {
            words: "The window could not be opened.".into(),
            details: error.to_string(),
        };
        let view = flow.view.failed(At::SignIn, &failure);
        let _ = flow.ask(&view).await;
        app::quit(&app);
    }
}

impl Flow {
    fn put(&self) {
        desk(&self.app).ui.put(&self.view);
    }

    fn step(&mut self, at: At, state: StepState, words: &str) {
        self.view.step(at, state, words);
        self.put();
    }

    async fn run(&mut self) -> Result<(), Stop> {
        let server = match desk(&self.app).store.settings().other {
            Some(address) => self.find_other(address).await?,
            None => self.find().await?,
        };
        desk(&self.app).set_home(&server.address);
        let server = self.git(server).await?;
        self.sign_in(&server).await
    }

    /// Shows a question and waits for the button. Closing the page is an answer too.
    async fn ask(&mut self, view: &View) -> Result<Answer, Stop> {
        if self.quiet {
            return Err(Stop::Later);
        }
        let (send, answer) = oneshot::channel();
        let state = desk(&self.app);
        state.ui.put(view);
        *state.ui.answer.lock().unwrap() = Some(send);
        if window::open_setup(&self.app).is_err() {
            return Err(Stop::Quit);
        }
        let answer = answer.await.map_err(|_| Stop::Quit)?;
        // The buttons are gone while the answer is worked on.
        state.ui.put(&View {
            actions: Vec::new(),
            ..view.clone()
        });
        match answer.id.as_str() {
            "quit" | "closed" => Err(Stop::Quit),
            "later" => Err(Stop::Later),
            "again" => Err(Stop::Again),
            ASIDE => Err(Stop::Aside),
            _ => Ok(answer),
        }
    }

    async fn fail<T>(&mut self, at: At, failure: &Failure) -> Result<T, Stop> {
        let view = self.view.failed(at, failure);
        match self.ask(&view).await {
            Err(stop) => {
                self.repair = at == At::Start && matches!(stop, Stop::Again);
                Err(stop)
            }
            Ok(_) => Err(Stop::Again),
        }
    }

    /// The table of `plan/55` §3.
    async fn find(&mut self) -> Result<Server, Stop> {
        self.step(At::Install, StepState::Doing, "Looking");
        let carried = Program(carried(&self.app));
        let mut status = match self.patiently(At::Install, carried.status()).await {
            Ok(status) => status,
            Err(failure) => return self.fail(At::Install, &failure).await,
        };
        if self.quiet && matches!(look(&status), Found::Stopped | Found::Starting) {
            // At login the system starts the service itself, at about the same time.
            status = wait_for(&carried, status).await;
        }
        let mut fresh = false;
        let found = look(&status);
        match &found {
            Found::Ready => {}
            Found::Another { version } => {
                let view = view::another(version, &status.address);
                self.ask(&view).await?;
                let address = status.address.clone();
                desk(&self.app)
                    .store
                    .change(|settings| settings.other = Some(address));
                return Err(Stop::Again);
            }
            Found::NoManager { reason } => {
                return self.fail(At::Install, &no_manager(reason)).await;
            }
            Found::Nothing | Found::Stopped | Found::Starting => {
                let at = if found == Found::Nothing {
                    fresh = !Path::new(&status.home).join("instance.sqlite").exists();
                    self.step(At::Install, StepState::Doing, "Installing");
                    At::Install
                } else {
                    self.step(At::Install, StepState::Done, "Installed");
                    self.step(At::Start, StepState::Doing, "Starting");
                    At::Start
                };
                if found != Found::Starting || self.repair {
                    status = match self.patiently(at, carried.install()).await {
                        Ok(status) => status,
                        Err(failure) => return self.fail(at, &failure).await,
                    };
                }
                if let Found::NoManager { reason } = look(&status) {
                    return self.fail(At::Install, &no_manager(&reason)).await;
                }
            }
        }
        self.step(At::Install, StepState::Done, "Installed");
        if look(&status) != Found::Ready {
            self.step(At::Start, StepState::Doing, "Starting");
            status = wait_for(&carried, status).await;
        }
        let (Found::Ready, Some(version)) = (look(&status), &status.answers) else {
            let failure = Failure {
                words: "zerohead is installed, but it does not answer.".into(),
                details: format!("{status:#?}"),
            };
            return self.fail(At::Start, &failure).await;
        };
        updates::carry(&self.app, &status.version);
        let version = format!("Version {version}");
        self.step(At::Install, StepState::Done, &version);
        self.step(At::Start, StepState::Done, "Running");
        Ok(Server {
            address: status.address.clone(),
            own: Some(status),
            fresh,
        })
    }

    /// Says that it goes on, when it takes longer than a person expects.
    async fn patiently<T>(&mut self, at: At, work: impl Future<Output = T>) -> T {
        tokio::pin!(work);
        for words in ["Still at work", "Still at work. It can take a few minutes"] {
            tokio::select! {
                done = &mut work => return done,
                () = tokio::time::sleep(SLOW) => self.step(at, StepState::Doing, words),
            }
        }
        work.await
    }

    async fn find_other(&mut self, address: String) -> Result<Server, Stop> {
        self.view.steps.clear();
        self.view.lead = None;
        self.put();
        let mut tries = if self.quiet { PATIENCE } else { 1 };
        while server::health(&address).await.is_none() {
            tries -= 1;
            if tries == 0 {
                // Its only other button stops using it.
                self.ask(&view::other_is_gone(&address)).await?;
                self.use_own();
                return Err(Stop::Again);
            }
            tokio::time::sleep(Duration::from_secs(1)).await;
        }
        Ok(Server {
            address,
            own: None,
            fresh: false,
        })
    }

    fn use_own(&self) {
        let store = &desk(&self.app).store;
        store.change(|settings| settings.other = None);
    }

    async fn git(&mut self, mut server: Server) -> Result<Server, Stop> {
        let Some(mut status) = server.own.take() else {
            return Ok(server);
        };
        let carried = Program(carried(&self.app));
        let skipped = desk(&self.app).store.settings().git_skipped;
        if status.git.found {
            self.step(At::Git, StepState::Done, "Found");
        } else if skipped || self.quiet {
            self.step(At::Git, StepState::Skipped, "Not there");
        } else {
            let mut problem = None;
            loop {
                self.step(At::Git, StepState::Asks, "Missing");
                let view = view::git_missing(&self.view, problem);
                let answer = tokio::select! {
                    answer = self.ask(&view) => answer?,
                    // Another installer is at work, or the person's own: go on once it is there.
                    found = git_appears(&carried) => {
                        status = found;
                        desk(&self.app).ui.answer.lock().unwrap().take();
                        Answer { id: "found".into(), value: String::new() }
                    }
                };
                match answer.id.as_str() {
                    "skip" => {
                        let store = &desk(&self.app).store;
                        store.change(|settings| settings.git_skipped = true);
                        self.step(At::Git, StepState::Skipped, "Skipped");
                        break;
                    }
                    "git" => {
                        self.step(At::Git, StepState::Doing, "Installing");
                        match git::install().await {
                            git::Outcome::Installed => {
                                status = self.after_git(&carried, status, server.fresh).await;
                                let words = if status.git.found {
                                    "Installed"
                                } else {
                                    "Installed. Used once this computer is restarted"
                                };
                                self.step(At::Git, StepState::Done, words);
                                break;
                            }
                            git::Outcome::Elsewhere(words) => problem = Some(words),
                        }
                    }
                    _ => {
                        if let Ok(now) = carried.status().await {
                            status = now;
                        }
                        if status.git.found {
                            self.step(At::Git, StepState::Done, "Found");
                            break;
                        }
                        problem = Some("Git is still not there.");
                    }
                }
            }
        }
        server.own = Some(status);
        Ok(server)
    }

    /// Windows gives a program a changed PATH only when it starts again, and starting zerohead
    /// again would cut a run short. Right after the first install there is none.
    async fn after_git(&self, carried: &Program, status: Status, fresh: bool) -> Status {
        #[cfg(windows)]
        if fresh && let Some(program) = &status.program {
            let _ = Program(program.path.clone()).restart().await;
            return wait_for(carried, status).await;
        }
        let _ = fresh;
        carried.status().await.unwrap_or(status)
    }

    async fn sign_in(&mut self, server: &Server) -> Result<(), Stop> {
        self.step(At::SignIn, StepState::Doing, "Signing in");
        let app = self.app.clone();
        let state = desk(&app);
        let home = server.own.as_ref().map(|status| status.home.as_str());
        let mine = state
            .store
            .credential()
            .filter(|credential| credential.is_for(&server.address, home));
        // Asked again only by the person: signing out in Settings has to hold.
        if let Some(credential) = mine {
            let known = !matches!(server::sign_in(&credential).await, SignIn::Out);
            if !known || state.signed_out.load(Ordering::SeqCst) {
                state.signed_out.store(true, Ordering::SeqCst);
                self.ask(&view::signed_out()).await?;
            }
            if known {
                if state.signed_out.swap(false, Ordering::SeqCst) {
                    // Still a paired device. Only the page has lost it.
                    let again = Credential {
                        delivered: false,
                        ..credential
                    };
                    return self.keep(again).await;
                }
                self.step(At::SignIn, StepState::Done, "Signed in");
                return Ok(());
            }
        }
        let program = server
            .own
            .as_ref()
            .and_then(|status| program_for_pairing(status, &carried(&self.app)));
        let credential = if let (Some(program), Some(status)) = (program, &server.own) {
            let code = match Program(program).pair(&status.home, status.port).await {
                Ok(code) => code.code,
                Err(failure) => return self.fail(At::SignIn, &failure).await,
            };
            match server::pair(&server.address, &code, home).await {
                Ok(credential) => credential,
                Err(words) => {
                    let details = String::new();
                    return self.fail(At::SignIn, &Failure { words, details }).await;
                }
            }
        } else {
            self.sign_in_with_code(&server.address, home).await?
        };
        state.signed_out.store(false, Ordering::SeqCst);
        self.keep(credential).await
    }

    async fn sign_in_with_code(
        &mut self,
        address: &str,
        home: Option<&str>,
    ) -> Result<Credential, Stop> {
        let mut problem: Option<String> = None;
        loop {
            let answer = self.ask(&view::code(problem.as_deref())).await?;
            if answer.id != "sign_in" {
                self.use_own();
                return Err(Stop::Again);
            }
            let code = answer.value.trim();
            if code.is_empty() {
                problem = Some("Type the pairing code first.".into());
                continue;
            }
            match server::pair(address, code, home).await {
                Ok(credential) => return Ok(credential),
                Err(words) => problem = Some(words),
            }
        }
    }

    async fn keep(&mut self, credential: Credential) -> Result<(), Stop> {
        if let Err(error) = desk(&self.app).store.save_credential(&credential) {
            let failure = Failure {
                words: "The sign-in could not be kept on this computer.".into(),
                details: error.to_string(),
            };
            return self.fail(At::SignIn, &failure).await;
        }
        self.step(At::SignIn, StepState::Done, "Signed in");
        Ok(())
    }
}

fn no_manager(reason: &str) -> Failure {
    Failure {
        words: "This computer cannot keep zerohead running in the background.".into(),
        details: reason.to_owned(),
    }
}

/// The server program inside the app.
fn carried(app: &AppHandle) -> PathBuf {
    #[cfg(debug_assertions)]
    if let Some(program) = std::env::var_os("ZEROHEAD_DESKTOP_PROGRAM") {
        return program.into();
    }
    app.path()
        .resource_dir()
        .unwrap_or_default()
        .join(if cfg!(windows) {
            "zerohead.exe"
        } else {
            "zerohead"
        })
}

async fn wait_for(program: &Program, mut status: Status) -> Status {
    for _ in 0..PATIENCE {
        if matches!(look(&status), Found::Ready | Found::Another { .. }) {
            break;
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
        if let Ok(now) = program.status().await {
            status = now;
        }
    }
    status
}

/// Ends once Git is on this computer.
async fn git_appears(program: &Program) -> Status {
    loop {
        tokio::time::sleep(GIT_CHECK).await;
        if let Ok(status) = program.status().await
            && status.git.found
        {
            return status;
        }
    }
}

/// Takes the service and its program away. The data stays, and the last page says where.
pub async fn remove(app: AppHandle) {
    let state = desk(&app);
    state.ui.answered(ASIDE, String::new());
    // Only an installation is not stopped for it.
    let one = tokio::time::timeout(Duration::from_secs(2), state.busy.lock()).await;
    let Ok(_one) = one else {
        window::show_setup(&app);
        return;
    };
    let mut flow = Flow {
        app: app.clone(),
        view: View::default(),
        quiet: false,
        repair: false,
    };
    let own = state.store.settings().other.is_none();
    let carried = Program(carried(&app));
    let home = if own {
        carried.status().await.ok().map(|status| status.home)
    } else {
        None
    };
    // The folder is only not known when the program did not answer, and then removing says why.
    let place = home.as_deref().or(own.then_some("your data folder"));
    let mut question = view::remove(place);
    let home = loop {
        match flow.ask(&question).await {
            Ok(answer) if answer.id == "remove" => {}
            _ => {
                window::close_setup(&app);
                return;
            }
        }
        if !own {
            break None;
        }
        let mut working = question.clone();
        working.title = "Removing zerohead".into();
        working.problem = None;
        working.details = None;
        working.actions.clear();
        state.ui.put(&working);
        app::stop_listening(&app);
        match carried.uninstall().await {
            Ok(removed) => break Some(removed.home),
            Err(failure) => {
                app::listen(&app);
                let actions = view::remove(place).actions;
                question = question.asking(&failure.words, &failure.details, actions);
            }
        }
    };
    app::stop_listening(&app);
    app::set_starts_at_login(&app, false);
    // The page's copy of the credential goes too. All windows share one storage.
    if let Some(page) = app.get_webview_window(window::SETUP) {
        let _ = page.clear_all_browsing_data();
    }
    if let Some(main) = app.get_webview_window(window::MAIN) {
        let _ = main.destroy();
    }
    state.store.forget();
    let _ = flow.ask(&view::removed(home.as_deref())).await;
    app.exit(0);
}
