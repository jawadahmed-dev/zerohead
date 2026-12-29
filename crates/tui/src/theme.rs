//! The dark colours of Ashfall (`DESIGN.md`) as terminal colours.
//!
//! Rules from `DESIGN.md`:
//! - The ember (`light`) is ONLY for what needs the owner.
//! - Water (`water`) is ONLY for what is running, NEVER as text.
//! - No red, green or blue, except `done` for a finished thread in Chats.
//! - `NO_COLOR` / `TERM=dumb` falls back to `Color::Reset` with text weight and glyphs.

use ratatui::style::Color;

use crate::state::AgentsState;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ColorMode {
    TrueColor,
    Ansi256,
    Plain,
}

impl ColorMode {
    pub fn from_env_values(
        no_color: Option<&str>,
        term: Option<&str>,
        colorterm: Option<&str>,
    ) -> Self {
        if no_color.is_some_and(|value| !value.is_empty()) {
            return Self::Plain;
        }
        if term.is_some_and(|value| value.eq_ignore_ascii_case("dumb")) {
            return Self::Plain;
        }
        if colorterm.is_some_and(|value| {
            let lower = value.to_ascii_lowercase();
            lower.contains("truecolor") || lower.contains("24bit")
        }) {
            return Self::TrueColor;
        }
        Self::Ansi256
    }

    pub fn detect() -> Self {
        Self::from_env_values(
            std::env::var("NO_COLOR").ok().as_deref(),
            std::env::var("TERM").ok().as_deref(),
            std::env::var("COLORTERM").ok().as_deref(),
        )
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Palette {
    pub page_bg: Color,
    pub side_bg: Color,
    pub raised_bg: Color,
    pub current_bg: Color,
    pub line: Color,
    pub text: Color,
    pub text_secondary: Color,
    pub text_muted: Color,
    /// Water: running indicator ONLY, never used as text colour.
    pub water: Color,
    /// The ember: ONLY for what needs the owner.
    pub light: Color,
    /// Only for a finished thread in Chats.
    pub done: Color,
    pub is_plain: bool,
}

impl Palette {
    pub fn for_state(mode: ColorMode, state: Option<AgentsState>) -> Self {
        match mode {
            ColorMode::Plain => Self {
                page_bg: Color::Reset,
                side_bg: Color::Reset,
                raised_bg: Color::Reset,
                current_bg: Color::Reset,
                line: Color::Reset,
                text: Color::Reset,
                text_secondary: Color::Reset,
                text_muted: Color::Reset,
                water: Color::Reset,
                light: Color::Reset,
                done: Color::Reset,
                is_plain: true,
            },
            ColorMode::TrueColor => Self {
                page_bg: Color::Rgb(0x15, 0x14, 0x13),
                side_bg: Color::Rgb(0x0e, 0x0d, 0x0d),
                raised_bg: Color::Rgb(0x22, 0x20, 0x1e),
                current_bg: Color::Rgb(0x35, 0x32, 0x30),
                line: Color::Rgb(0x30, 0x2e, 0x2d),
                text: Color::Rgb(0xeb, 0xe6, 0xdf),
                text_secondary: Color::Rgb(0xb0, 0xa9, 0x9f),
                text_muted: Color::Rgb(0xaa, 0xa3, 0x9a),
                water: Color::Rgb(0x8f, 0xb3, 0xb0),
                light: Color::Rgb(0xff, 0x8a, 0x55),
                done: Color::Rgb(0xa3, 0xb8, 0x6c),
                is_plain: false,
            },
            ColorMode::Ansi256 => {
                let (page_bg, side_bg, raised_bg) = match state {
                    Some(AgentsState::Stopped) => (
                        Color::Indexed(233),
                        Color::Indexed(232),
                        Color::Indexed(234),
                    ),
                    _ => (
                        Color::Indexed(234),
                        Color::Indexed(233),
                        Color::Indexed(235),
                    ),
                };
                Self {
                    page_bg,
                    side_bg,
                    raised_bg,
                    current_bg: Color::Indexed(236),
                    line: Color::Indexed(238),
                    text: Color::Indexed(254),
                    text_secondary: Color::Indexed(250),
                    text_muted: Color::Indexed(247),
                    water: Color::Indexed(109),
                    light: Color::Indexed(209),
                    done: Color::Indexed(143),
                    is_plain: false,
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn no_color_and_dumb_term_use_plain_mode() {
        assert_eq!(
            ColorMode::from_env_values(Some("1"), Some("xterm-256color"), Some("truecolor")),
            ColorMode::Plain
        );
        assert_eq!(
            ColorMode::from_env_values(Some(""), Some("xterm-256color"), Some("truecolor")),
            ColorMode::TrueColor
        );
        assert_eq!(
            ColorMode::from_env_values(None, Some("dumb"), Some("truecolor")),
            ColorMode::Plain
        );
        assert_eq!(
            ColorMode::from_env_values(None, Some("xterm-256color"), Some("24bit")),
            ColorMode::TrueColor
        );
        assert_eq!(
            ColorMode::from_env_values(None, Some("xterm-256color"), None),
            ColorMode::Ansi256
        );
    }

    #[test]
    fn plain_palette_uses_only_reset_colours() {
        for state in [
            None,
            Some(AgentsState::Quiet),
            Some(AgentsState::Working),
            Some(AgentsState::Needs),
            Some(AgentsState::Stopped),
        ] {
            let p = Palette::for_state(ColorMode::Plain, state);
            assert!(p.is_plain);
            assert_eq!(p.page_bg, Color::Reset);
            assert_eq!(p.side_bg, Color::Reset);
            assert_eq!(p.raised_bg, Color::Reset);
            assert_eq!(p.water, Color::Reset);
            assert_eq!(p.light, Color::Reset);
        }
    }

    #[test]
    fn truecolor_is_ashfall_whatever_the_agents_do() {
        let tokens = include_str!("../../../design/tokens.css");
        let dark = tokens.split("\n:root {").nth(1).unwrap();
        let token = |name: &str| {
            let hex = dark.split(&format!("  --{name}: #")).nth(1).unwrap();
            let part = |at: usize| u8::from_str_radix(&hex[at..at + 2], 16).unwrap();
            Color::Rgb(part(0), part(2), part(4))
        };
        let palette = Palette::for_state(ColorMode::TrueColor, Some(AgentsState::Working));
        for (name, colour) in [
            ("page", palette.page_bg),
            ("side", palette.side_bg),
            ("raised", palette.raised_bg),
            ("text", palette.text),
            ("text-secondary", palette.text_secondary),
            ("text-muted", palette.text_muted),
            ("water", palette.water),
            ("light", palette.light),
            ("done", palette.done),
        ] {
            assert_eq!(colour, token(name), "{name}");
        }
        for state in [AgentsState::Quiet, AgentsState::Needs, AgentsState::Stopped] {
            assert_eq!(
                Palette::for_state(ColorMode::TrueColor, Some(state)),
                palette
            );
        }
    }
}
