//! Usage statistics (`plan/54`): the notice on Home, and Settings → Usage statistics. The words are
//! the app's. Only a computer of API level 82 has any of this.

use crossterm::event::KeyCode;
use ratatui::text::Line;
use zerohead_core::rpc::Empty;
use zerohead_core::{
    TELEMETRY_API_LEVEL, TelemetryNotice, TelemetryPreviewResult, TelemetryStatus,
    TelemetryUpdateParams,
};

use crate::browse::Call;
use crate::client::RpcClient;
use crate::memory_ui::{muted_line, text_line, wrap_plain};
use crate::settings::{
    Load, ON_THE_COMPUTER, Overlay, Settings, SettingsCall, SettingsEffect, SettingsView,
};
use crate::settings_ui::load_note;
use crate::state::AppState;
use crate::theme::Palette;
use crate::updates::NotesPopup;

const NOTICE: &str = "zerohead sends usage statistics once a day: counts and a random ID, never your names, messages or files. Settings, Usage statistics shows what is sent.";
const ABOUT: &str = "Once a day, a small message helps us see how zerohead is used: counts of your agents, tasks and runs, which parts are set up, the version, your system and country, and a random ID. It never holds names, messages, memory, file paths, email addresses or passwords. Turning this off also deletes the ID from the computer.";

#[derive(Debug, Clone, PartialEq)]
pub enum TelemetryCall {
    Load,
    Update(TelemetryUpdateParams),
    Preview,
}

#[derive(Debug, Clone)]
pub enum TelemetryAnswer {
    Status(TelemetryStatus),
    /// The message as it would be sent now.
    Message(Option<String>),
}

#[derive(Debug, Clone, Default)]
pub struct Telemetry {
    pub load: Load<TelemetryStatus>,
    pub busy: bool,
    /// Home drew the notice. The computer sends nothing before it is told so.
    drawn: std::cell::Cell<bool>,
    reported: bool,
}

pub async fn execute(client: &RpcClient, call: TelemetryCall) -> Result<TelemetryAnswer, String> {
    match call {
        TelemetryCall::Load => client
            .call("telemetry.status", &Empty {})
            .await
            .map(TelemetryAnswer::Status),
        TelemetryCall::Update(params) => client
            .call("telemetry.update", &params)
            .await
            .map(TelemetryAnswer::Status),
        TelemetryCall::Preview => client
            .call::<_, TelemetryPreviewResult>("telemetry.preview", &Empty {})
            .await
            .map(|answer| {
                TelemetryAnswer::Message(
                    answer
                        .message
                        .and_then(|message| serde_json::to_string_pretty(&message).ok()),
                )
            }),
    }
    .map_err(crate::format_tui_error)
}

fn notice(notice: TelemetryNotice) -> TelemetryCall {
    TelemetryCall::Update(TelemetryUpdateParams {
        notice: Some(notice),
        ..Default::default()
    })
}

fn turn(on: bool) -> TelemetryCall {
    TelemetryCall::Update(TelemetryUpdateParams {
        enabled: Some(on),
        ..Default::default()
    })
}

impl AppState {
    pub(crate) fn telemetry_notice(&self) -> bool {
        self.api_level >= TELEMETRY_API_LEVEL
            && self.can_change_settings()
            && self
                .settings
                .telemetry
                .load
                .data
                .as_ref()
                .is_some_and(|status| status.notice)
    }

    /// After a draw: says once that the notice was on the screen.
    pub(crate) fn telemetry_shown(&mut self) -> Option<Call> {
        let telemetry = &mut self.settings.telemetry;
        if telemetry.reported || !telemetry.drawn.get() {
            return None;
        }
        telemetry.reported = true;
        Some(Call::Settings(SettingsCall::Telemetry(notice(
            TelemetryNotice::Shown,
        ))))
    }

    /// `T` and `O` on Home, only while the notice is there.
    pub(crate) fn telemetry_key(&mut self, code: KeyCode) -> Option<Vec<Call>> {
        if !self.telemetry_notice() {
            return None;
        }
        let call = match code {
            KeyCode::Char('T') => turn(false),
            KeyCode::Char('O') => notice(TelemetryNotice::Closed),
            _ => return None,
        };
        if self.settings.telemetry.busy {
            return Some(Vec::new());
        }
        self.settings.telemetry.busy = true;
        Some(vec![Call::Settings(SettingsCall::Telemetry(call))])
    }
}

/// The notice's lines on Home.
pub(crate) fn draw_notice(
    lines: &mut Vec<Line<'static>>,
    app: &AppState,
    width: usize,
    palette: &Palette,
) {
    if !app.telemetry_notice() {
        return;
    }
    lines.extend(
        wrap_plain(NOTICE, width)
            .into_iter()
            .map(|row| muted_line(row, palette)),
    );
    lines.push(text_line("T Turn off  O OK", palette));
    app.settings.telemetry.drawn.set(true);
}

impl Settings {
    pub(crate) fn telemetry_open(&mut self) -> Option<SettingsCall> {
        if self.telemetry.load.asked {
            return None;
        }
        self.telemetry.load.begin();
        Some(SettingsCall::Telemetry(TelemetryCall::Load))
    }

    /// `o` Off, `n` On, `v` the message, `i` a new ID. Enter and Space change nothing.
    pub(crate) fn telemetry_section_key(
        &mut self,
        code: KeyCode,
        view: &SettingsView<'_>,
    ) -> Option<SettingsEffect> {
        let status = self.telemetry.load.data.as_ref()?;
        let sends = status.enabled && status.why_not.is_none();
        let call = match code {
            KeyCode::Char('v') if sends => TelemetryCall::Preview,
            KeyCode::Char('o' | 'n' | 'i') if !view.can_change_settings() => {
                return Some(SettingsEffect::Notice(ON_THE_COMPUTER.into()));
            }
            KeyCode::Char('o') if status.enabled => turn(false),
            KeyCode::Char('n') if !status.enabled => turn(true),
            KeyCode::Char('i') if sends => TelemetryCall::Update(TelemetryUpdateParams {
                new_id: Some(true),
                ..Default::default()
            }),
            KeyCode::Char('o' | 'n' | 'i' | 'v') => return Some(SettingsEffect::Handled),
            _ => return None,
        };
        if self.telemetry.busy {
            return Some(SettingsEffect::Handled);
        }
        self.telemetry.busy = true;
        // A held `i` makes one ID.
        self.latch = Some(code);
        Some(SettingsEffect::Calls(vec![SettingsCall::Telemetry(call)]))
    }

    /// The words to say, if any.
    pub(crate) fn telemetry_apply(
        &mut self,
        call: &TelemetryCall,
        result: Result<TelemetryAnswer, String>,
    ) -> Option<String> {
        // The first read and the report of the notice are not the owner's press.
        let own = !matches!(call, TelemetryCall::Load) && *call != notice(TelemetryNotice::Shown);
        if own {
            self.telemetry.busy = false;
        }
        match result {
            Ok(TelemetryAnswer::Status(status)) => {
                self.telemetry.load.done(Ok(status), "usage statistics");
                matches!(call, TelemetryCall::Update(params) if params.new_id == Some(true))
                    .then(|| "This computer has a new ID.".to_owned())
            }
            Ok(TelemetryAnswer::Message(message)) => {
                if let Some(message) = message
                    && self.overlay.is_none()
                    && self.section == crate::settings::Section::Telemetry
                {
                    self.overlay = Some(Overlay::NotesPopup(NotesPopup::from_lines(
                        "What is sent".to_owned(),
                        message.lines().map(str::to_owned).collect(),
                    )));
                }
                None
            }
            Err(message) if own => Some(message),
            Err(message) => {
                if matches!(call, TelemetryCall::Load) {
                    self.telemetry.load.done(Err(message), "usage statistics");
                } else {
                    self.telemetry.reported = false;
                    self.telemetry.drawn.set(false);
                }
                None
            }
        }
    }
}

pub(crate) fn on_off(status: &TelemetryStatus) -> &'static str {
    if status.enabled { "on" } else { "off" }
}

pub(crate) fn draw_section(
    lines: &mut Vec<Line<'static>>,
    s: &Settings,
    view: &SettingsView<'_>,
    width: usize,
    palette: &Palette,
) -> usize {
    let load = &s.telemetry.load;
    if load_note(lines, load, "usage statistics", palette) {
        return 0;
    }
    let Some(status) = load.data.as_ref() else {
        return 0;
    };
    let mut quiet = |text: &str| {
        lines.extend(
            wrap_plain(text, width)
                .into_iter()
                .map(|row| muted_line(row, palette)),
        );
    };
    quiet(ABOUT);
    if let Some(why) = &status.why_not {
        quiet(why);
    }
    lines.push(Line::raw(""));
    lines.push(text_line(
        format!("Usage statistics are {}.", on_off(status)),
        palette,
    ));
    let sends = status.enabled && status.why_not.is_none();
    if sends {
        lines.push(text_line("v  See what is sent", palette));
    }
    if !view.can_change_settings() {
        lines.push(muted_line(ON_THE_COMPUTER, palette));
    } else {
        if status.enabled {
            lines.push(text_line("o  Turn off", palette));
        } else {
            lines.push(text_line("n  Turn on", palette));
        }
        if sends {
            lines.push(text_line("i  Make a new ID", palette));
        }
    }
    0
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::state::{KeyAction, Screen};
    use crossterm::event::KeyEvent;

    fn app(notice: bool) -> AppState {
        let mut app = AppState {
            api_level: TELEMETRY_API_LEVEL,
            screen: Screen::Home,
            ..Default::default()
        };
        app.settings.telemetry.load.data = Some(TelemetryStatus {
            enabled: true,
            why_not: None,
            notice,
            last_sent_at: None,
        });
        app
    }

    #[test]
    fn the_notice_is_reported_once_and_only_after_it_was_drawn() {
        let mut app = app(true);
        assert!(app.telemetry_shown().is_none());
        let mut lines = Vec::new();
        let palette = Palette::for_state(crate::theme::ColorMode::Plain, None);
        draw_notice(&mut lines, &app, 50, &palette);
        assert!(!lines.is_empty());
        assert_eq!(
            app.telemetry_shown(),
            Some(Call::Settings(SettingsCall::Telemetry(notice(
                TelemetryNotice::Shown
            ))))
        );
        assert!(app.telemetry_shown().is_none());
        // It did not arrive: the next draw says it again.
        app.settings
            .telemetry_apply(&notice(TelemetryNotice::Shown), Err("gone".into()));
        assert!(app.telemetry_shown().is_none());
        draw_notice(&mut lines, &app, 50, &palette);
        assert!(app.telemetry_shown().is_some());
    }

    #[test]
    fn home_turns_it_off_with_one_press() {
        let mut open = app(true);
        let KeyAction::Calls(calls) = open.handle_key(KeyEvent::from(KeyCode::Char('T'))) else {
            panic!("nothing sent");
        };
        assert_eq!(
            calls,
            vec![Call::Settings(SettingsCall::Telemetry(turn(false)))]
        );
        assert!(open.telemetry_key(KeyCode::Char('T')).unwrap().is_empty());
        assert!(app(false).telemetry_key(KeyCode::Char('T')).is_none());
    }
}
