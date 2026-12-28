//! What the server says over `/ws` (`plan/55` §13), read into what the app shows.

use std::collections::BTreeMap;
use std::time::Duration;

use serde::Deserialize;
use serde_json::Value;

/// The first level with `notices.listen`. An older server gives no notices.
pub const NOTICES_API_LEVEL: u64 = 84;
/// Where zerohead is updated.
pub const UPDATES: &str = "/settings/general";

const MAX_TITLE: usize = 200;
const MAX_BODY: usize = 600;

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Notice {
    Alert {
        #[serde(default)]
        title: String,
        #[serde(default)]
        body: String,
        #[serde(default)]
        navigate: String,
    },
    Live {
        company_id: String,
        state: State,
        #[serde(default)]
        title: String,
        #[serde(default)]
        body: String,
        #[serde(default)]
        navigate: String,
    },
}

/// In the order of what matters more (`DESIGN.md`, "Overview").
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum State {
    Quiet,
    Working,
    Needs,
    Stopped,
}

/// The notice in a frame of the socket, or `None` for every other frame.
pub fn read(frame: &Value) -> Option<Notice> {
    if frame.get("event")?.as_str()? != "notice.posted" {
        return None;
    }
    let data = frame.get("data")?;
    Notice::deserialize(data.get("notice").unwrap_or(data)).ok()
}

/// One line of plain text, cut at `max` characters.
fn clip(text: &str, max: usize, lines: bool) -> String {
    let text: String = text
        .chars()
        .map(|c| match c {
            '\n' if lines => c,
            c if c.is_control() => ' ',
            c => c,
        })
        .collect();
    let text = text.trim();
    if text.chars().count() <= max {
        return text.to_owned();
    }
    let cut: String = text.chars().take(max - 1).collect();
    format!("{cut}…")
}

pub fn title(text: &str) -> String {
    match clip(text, MAX_TITLE, false) {
        text if text.is_empty() => "zerohead".into(),
        text => text,
    }
}

pub fn body(text: &str) -> String {
    clip(text, MAX_BODY, true)
}

/// The state of every company, for the tray.
#[derive(Debug, Default)]
pub struct Board(BTreeMap<String, Live>);

#[derive(Debug, Clone, PartialEq, Eq)]
struct Live {
    state: State,
    title: String,
    navigate: String,
}

/// What the tray says.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Summary {
    /// Something waits for the owner, so the icon gets its mark.
    pub needs: bool,
    pub sentence: String,
    pub navigate: Option<String>,
}

impl Summary {
    pub fn plain(sentence: &str) -> Self {
        Self {
            needs: false,
            sentence: sentence.to_owned(),
            navigate: None,
        }
    }
}

impl Board {
    pub fn set(&mut self, company: String, state: State, title: &str, navigate: String) {
        self.0.insert(
            company,
            Live {
                state,
                title: clip(title, 80, false),
                navigate,
            },
        );
    }

    /// The company that matters most, and how many more need the owner too.
    pub fn summary(&self) -> Summary {
        let Some(top) = self.0.values().max_by_key(|live| live.state) else {
            return Summary::plain("Nothing needs you");
        };
        let waiting = |live: &&Live| live.state >= State::Needs;
        let more = self.0.values().filter(waiting).count().saturating_sub(1);
        let mut sentence = match (top.state, top.title.as_str()) {
            (State::Quiet, _) => "Nothing needs you".to_owned(),
            (State::Working, "") => "Agents are at work".to_owned(),
            (State::Needs, "") => "Something needs you".to_owned(),
            (State::Stopped, "") => "A company is stopped".to_owned(),
            (_, title) => title.to_owned(),
        };
        match more {
            0 => {}
            1 => sentence.push_str(", and one more company needs you"),
            more => sentence.push_str(&format!(", and {more} more companies need you")),
        }
        Summary {
            needs: waiting(&top),
            sentence,
            navigate: (top.state != State::Quiet).then(|| top.navigate.clone()),
        }
    }
}

/// What the tray says when zerohead is older than [`NOTICES_API_LEVEL`].
pub fn too_old() -> Summary {
    Summary {
        navigate: Some(UPDATES.to_owned()),
        ..Summary::plain("Update zerohead to get notifications")
    }
}

/// How long to wait before the next try, after `failures` in a row.
pub fn wait(failures: u32) -> Duration {
    Duration::from_secs((1u64 << failures.min(6)).min(60))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn an_old_zerohead_is_said_in_the_tray_and_leads_to_its_updates() {
        let old = too_old();
        assert!(old.sentence.starts_with("Update zerohead"));
        assert_eq!(old.navigate.as_deref(), Some("/settings/general"));
        // Nothing waits for an answer, so the icon has no mark.
        assert!(!old.needs);
    }

    #[test]
    fn frames_are_read_as_the_contract_says() {
        let alert = json!({"event":"notice.posted","seq":4,"data":{"kind":"alert","title":"Approval needed","body":"Ada wants to send an email.","navigate":"/approvals/1"}});
        assert_eq!(
            read(&alert),
            Some(Notice::Alert {
                title: "Approval needed".into(),
                body: "Ada wants to send an email.".into(),
                navigate: "/approvals/1".into(),
            })
        );
        let live = json!({"event":"notice.posted","data":{"kind":"live","company_id":"c-1","state":"needs","title":"Two things need you","body":"x","navigate":"/inbox"}});
        assert!(matches!(
            read(&live),
            Some(Notice::Live {
                state: State::Needs,
                ..
            })
        ));
        for other in [
            json!({"event":"update.changed","data":{"kind":"alert"}}),
            json!({"event":"notice.posted","data":{"kind":"later"}}),
            json!({"event":"notice.posted","data":{"kind":"live","company_id":"c","state":"new"}}),
            json!({"id":"1","ok":true}),
        ] {
            assert_eq!(read(&other), None, "{other}");
        }
    }

    #[test]
    fn long_and_odd_words_are_made_fit() {
        assert_eq!(title(" a\nb\u{7} "), "a b");
        assert_eq!(title(""), "zerohead");
        assert_eq!(title(&"é".repeat(300)).chars().count(), 200);
        assert_eq!(body("a\nb\tc"), "a\nb c");
    }

    #[test]
    fn the_tray_says_what_matters_most() {
        let mut board = Board::default();
        assert_eq!(board.summary(), Summary::plain("Nothing needs you"));
        board.set("a".into(), State::Quiet, "", "/".into());
        assert_eq!(board.summary(), Summary::plain("Nothing needs you"));
        board.set(
            "b".into(),
            State::Working,
            "One agent is at work",
            "/tasks/1".into(),
        );
        let summary = board.summary();
        assert!(!summary.needs);
        assert_eq!(summary.sentence, "One agent is at work");
        board.set(
            "a".into(),
            State::Needs,
            "Ada needs an answer",
            "/inbox".into(),
        );
        let summary = board.summary();
        assert!(summary.needs);
        assert_eq!(summary.sentence, "Ada needs an answer");
        assert_eq!(summary.navigate.as_deref(), Some("/inbox"));
        board.set("b".into(), State::Stopped, "Acme is stopped", "/".into());
        assert_eq!(
            board.summary().sentence,
            "Acme is stopped, and one more company needs you"
        );
        board.set("b".into(), State::Quiet, "", "/".into());
        board.set("a".into(), State::Quiet, "", "/".into());
        assert!(!board.summary().needs);
    }

    #[test]
    fn the_waits_grow_and_stop_at_a_minute() {
        let waits: Vec<u64> = (0..9).map(|n| wait(n).as_secs()).collect();
        assert_eq!(waits, [1, 2, 4, 8, 16, 32, 60, 60, 60]);
        assert_eq!(wait(u32::MAX).as_secs(), 60);
    }
}
