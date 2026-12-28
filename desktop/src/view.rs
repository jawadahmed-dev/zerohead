//! What the setup page shows. The page only draws it, so every word is here and can be tested.

use serde::Serialize;

use crate::program::Failure;

#[derive(Debug, Clone, Default, PartialEq, Serialize)]
pub struct View {
    pub title: String,
    pub lead: Option<String>,
    pub steps: Vec<Step>,
    pub problem: Option<String>,
    /// The raw output behind the problem, folded away.
    pub details: Option<String>,
    pub field: Option<Field>,
    pub actions: Vec<Action>,
    /// A question about stopping or removing something: the picture is lower (`DESIGN.md`).
    pub calm: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Step {
    pub name: &'static str,
    pub state: StepState,
    pub words: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum StepState {
    Waiting,
    Doing,
    Done,
    /// It needs the person.
    Asks,
    Skipped,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Field {
    pub label: String,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Action {
    pub id: &'static str,
    pub label: String,
    pub look: Look,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Look {
    /// At most one on the page.
    Main,
    Outline,
    Plain,
}

pub fn action(id: &'static str, label: &str, look: Look) -> Action {
    Action {
        id,
        label: label.to_owned(),
        look,
    }
}

/// The steps of the first start, in order.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(usize)]
pub enum At {
    Install = 0,
    Start = 1,
    Git = 2,
    SignIn = 3,
}

impl View {
    /// `first` is the start that sets everything up. Later ones only look.
    pub fn starting(first: bool) -> Self {
        let step = |name| Step {
            name,
            state: StepState::Waiting,
            words: "Waiting".into(),
        };
        Self {
            title: if first {
                "Setting up zerohead".into()
            } else {
                "Starting zerohead".into()
            },
            lead: first.then(|| {
                "zerohead runs in the background on this computer, so your agents keep working when this window is closed.".into()
            }),
            steps: vec![
                step("Install zerohead"),
                step("Start it"),
                step("Look for Git"),
                step("Sign in"),
            ],
            ..Self::default()
        }
    }

    pub fn step(&mut self, at: At, state: StepState, words: &str) {
        // A zerohead this app did not install has no steps.
        if let Some(step) = self.steps.get_mut(at as usize) {
            step.state = state;
            step.words = words.to_owned();
        }
    }

    /// The same page with a question. The one on the page before is gone.
    pub fn asking(&self, problem: &str, details: &str, actions: Vec<Action>) -> Self {
        Self {
            problem: Some(problem.to_owned()),
            details: (!details.trim().is_empty()).then(|| details.trim().to_owned()),
            actions,
            ..self.clone()
        }
    }

    pub fn failed(&mut self, at: At, failure: &Failure) -> Self {
        self.step(at, StepState::Failed, "Did not work");
        self.asking(
            &failure.words,
            &failure.details,
            vec![
                action("quit", "Quit", Look::Plain),
                action("again", "Try again", Look::Main),
            ],
        )
    }
}

/// Another zerohead answers at the address, usually one inside WSL.
pub fn another(version: &str, address: &str) -> View {
    let place = address.trim_start_matches("http://");
    let wsl = if cfg!(windows) {
        " It may be one you installed inside WSL."
    } else {
        ""
    };
    View {
        title: "zerohead is already running".into(),
        lead: Some(format!(
            "Another zerohead ({version}) answers at {place} on this computer.{wsl} This app can use that one, and then installs nothing."
        )),
        actions: vec![
            action("quit", "Quit", Look::Plain),
            action("again", "Look again", Look::Outline),
            action(
                "use",
                "Use the zerohead that is already running",
                Look::Main,
            ),
        ],
        ..View::default()
    }
}

/// The one place that asks for a code: a zerohead this app did not install.
pub fn code(problem: Option<&str>) -> View {
    View {
        title: "Sign in to that zerohead".into(),
        lead: Some(
            "Type a pairing code from it. Where it is installed, the command “zerohead pair” shows one."
                .into(),
        ),
        problem: problem.map(str::to_owned),
        field: Some(Field {
            label: "Pairing code".into(),
        }),
        actions: vec![
            action("quit", "Quit", Look::Plain),
            action("own", "Do not use it", Look::Outline),
            action("sign_in", "Sign in", Look::Main),
        ],
        ..View::default()
    }
}

pub fn other_is_gone(address: &str) -> View {
    let place = address.trim_start_matches("http://");
    View {
        title: "zerohead does not answer".into(),
        lead: Some(format!(
            "This app uses a zerohead at {place} that it did not install, and that one is not running. Start it, then try again."
        )),
        actions: vec![
            action("quit", "Quit", Look::Plain),
            action("own", "Install one with this app", Look::Outline),
            action("again", "Try again", Look::Main),
        ],
        ..View::default()
    }
}

pub fn signed_out() -> View {
    View {
        title: "Sign in again".into(),
        lead: Some(
            "This app was signed out of zerohead. Your agents, chats and files are as they were."
                .into(),
        ),
        actions: vec![
            action("later", "Not now", Look::Plain),
            action("sign_in", "Sign in again", Look::Main),
        ],
        ..View::default()
    }
}

/// `home` is the data folder, or `None` for a zerohead this app did not install.
pub fn remove(home: Option<&str>) -> View {
    View {
        title: "Remove zerohead from this computer?".into(),
        lead: Some(match home {
            Some(home) => format!(
                "Your agents stop, and zerohead no longer runs in the background. Your companies, chats and files stay in {home}."
            ),
            None => "This app is signed out and no longer starts when you log in. The zerohead it uses was installed in another way and stays."
                .into(),
        }),
        actions: vec![
            action("back", "Go back", Look::Plain),
            action("remove", "Remove zerohead", Look::Outline),
        ],
        calm: true,
        ..View::default()
    }
}

pub fn removed(home: Option<&str>) -> View {
    let app = match std::env::consts::OS {
        "windows" => "Uninstall the app itself in Windows Settings, under Apps.",
        "macos" => "Move the app itself from Applications to the Trash.",
        _ => "Remove the app itself where you installed it.",
    };
    let data = home.map(|home| {
        format!("Your companies, chats and files are still in {home}. Delete that folder yourself if you do not want them. ")
    });
    View {
        title: "zerohead is removed".into(),
        lead: Some(format!("{}{app}", data.unwrap_or_default())),
        actions: vec![action("quit", "Quit", Look::Main)],
        calm: true,
        ..View::default()
    }
}

/// What to say and offer when Git is missing. Each system installs it in its own way.
pub fn git_missing(view: &View, problem: Option<&str>) -> View {
    let (words, button) = match std::env::consts::OS {
        "windows" | "macos" => (
            "Git is not on this computer. zerohead keeps your company's memory with it, so that every change can be undone.",
            Some("Install Git"),
        ),
        _ => (
            "Git is not on this computer. zerohead keeps your company's memory with it, so that every change can be undone. Install the package named “git” with your software app, then press Check again.",
            None,
        ),
    };
    let mut actions = vec![action("skip", "Skip for now", Look::Plain)];
    match button {
        Some(label) => {
            actions.push(action("check", "Check again", Look::Outline));
            actions.push(action("git", label, Look::Main));
        }
        None => actions.push(action("check", "Check again", Look::Main)),
    }
    view.asking(problem.unwrap_or(words), "", actions)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_page_has_at_most_one_main_button_and_a_way_out() {
        let mut starting = View::starting(true);
        let failure = Failure {
            words: "The port is taken.".into(),
            details: " raw \n".into(),
        };
        let failed = starting.failed(At::Start, &failure);
        assert_eq!(failed.steps[1].state, StepState::Failed);
        assert_eq!(failed.details.as_deref(), Some("raw"));
        for view in [
            failed,
            another("0.34.0", "http://localhost:4747"),
            code(None),
            other_is_gone("http://localhost:4747"),
            signed_out(),
            remove(Some("/home/a/z")),
            removed(Some("/home/a/z")),
            git_missing(&starting, None),
        ] {
            let main = view.actions.iter().filter(|a| a.look == Look::Main);
            assert!(main.count() <= 1, "{}", view.title);
            assert!(!view.actions.is_empty(), "{}", view.title);
        }
    }

    #[test]
    fn removing_says_where_the_data_stays_before_and_after() {
        for view in [remove(Some("/home/a/z")), removed(Some("/home/a/z"))] {
            assert!(view.lead.unwrap().contains("/home/a/z"));
        }
        // Nothing is pressed by a held Enter: the first button is the way back.
        assert_eq!(remove(None).actions[0].id, "back");
    }

    #[test]
    fn a_question_does_not_stay_on_the_next_page() {
        let view = View::starting(false).asking("Why", "raw", vec![]);
        let next = view.asking("Other", "", vec![]);
        assert_eq!(next.problem.as_deref(), Some("Other"));
        assert_eq!(next.details, None);
    }
}
