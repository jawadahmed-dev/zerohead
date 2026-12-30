//! What zerohead knows about each tool that speaks the Agent Client Protocol: how to start it, how
//! it is told to ask first, and what the owner should know before he chooses it. Where each line
//! comes from, with the address and the day it was read, is in `ADAPTER-NOTES.md`. Nothing about
//! what a tool can do is here: it says that itself (`probe`).

use zerohead_core::AcpTool;

/// What is fixed about one of these tools. Its program, its installer and its folders are in
/// `harness::spec`, like those of every other tool.
#[derive(Debug, Clone, Copy)]
pub struct Tool {
    pub kind: AcpTool,
    /// The arguments that make its program speak the protocol.
    pub start: &'static [&'static str],
    /// The names its mode "ask before you do something" has. None: its docs name no such mode, so
    /// the tool decides itself what it asks about.
    pub ask_modes: &'static [&'static str],
    /// Ways to sign in that only take up a sign-in of before, and open nothing, with the variable
    /// that has to be set for one. A tool that has any wants to hear it before the first session.
    pub quiet_sign_in: &'static [(&'static str, Option<&'static str>)],
    /// The names its own shell has in the field that names a tool. A command of it comes with a
    /// description by a model, which is no part of what the owner allows.
    pub shell: &'static [&'static str],
    /// A command of its shell comes as the title, with nothing that names the tool.
    pub command_is_title: bool,
    /// The title of a question is the name of the tool, written by the program and by no model.
    pub title_is_name: bool,
    /// It leaves words out of a longer request, and marks that.
    pub cuts_at: Option<usize>,
    /// What a question says that comes without the input.
    pub without_input: WithoutInput,
    /// It opens no session before it is signed in, so an open one says that it is.
    pub needs_sign_in: bool,
    /// What the owner is told before he chooses it.
    pub notes: &'static [&'static str],
}

/// How much the owner can read of a question that does not hold what the tool is told. Many tools cut
/// their titles. Those that send the input beside it lose nothing by that.
#[derive(Debug, Clone, Copy)]
pub enum WithoutInput {
    /// Nothing is known about it, or it sends the input each time.
    Unknown,
    /// Gemini CLI: only the title says it. A command of its shell, a change of a file and a tool
    /// from outside are whole. Of its other tools only those whose title shows what they really
    /// use, however a model fills in the fields: the kind and how the title begins.
    Titles(&'static [(&'static str, &'static str)]),
    /// Kimi Code, when a helper of it asks: a command, a change and the values stand as a text
    /// beside the title. When there is none, its title and its sentence are only a preview.
    Texts,
}

pub const fn tool(tool: AcpTool) -> Tool {
    match tool {
        AcpTool::Gemini => Tool {
            kind: tool,
            start: &["--acp"],
            ask_modes: &["default"],
            quiet_sign_in: &[],
            shell: &[],
            command_is_title: true,
            title_is_name: false,
            cuts_at: Some(500),
            without_input: WithoutInput::Titles(&[
                ("fetch", "Processing URLs and instructions from prompt: \""),
                ("search", "Searching the web for: \""),
            ]),
            needs_sign_in: true,
            notes: &[
                "Google ended the free use of Gemini CLI, and the use with Google AI Pro and \
                 Ultra, on June 18, 2026. It needs Gemini Code Assist Standard or Enterprise, or \
                 paid access of your own. Antigravity is Google's tool for the other plans.",
                "Gemini CLI does not tell zerohead what a run costs. zerohead then counts an \
                 estimate.",
            ],
        },
        AcpTool::Grok => Tool {
            kind: tool,
            start: &["--no-auto-update", "agent", "stdio"],
            ask_modes: &[],
            quiet_sign_in: &[("xai.api_key", Some("XAI_API_KEY")), ("cached_token", None)],
            shell: &[],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: true,
            notes: &[
                "Grok Build may not tell zerohead what a run costs. zerohead then counts an \
                 estimate.",
                "Grok Build decides itself what it asks you about.",
            ],
        },
        AcpTool::Copilot => Tool {
            kind: tool,
            start: &["--acp", "--stdio"],
            ask_modes: &[],
            quiet_sign_in: &[],
            shell: &[],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: false,
            notes: &[
                "Needs a GitHub account with Copilot.",
                "GitHub Copilot may not tell zerohead what a run costs, or say it in its own \
                 credits. zerohead then counts an estimate.",
                "GitHub Copilot decides itself what it asks you about.",
            ],
        },
        AcpTool::Goose => Tool {
            kind: tool,
            start: &["acp"],
            ask_modes: &["approve"],
            quiet_sign_in: &[],
            shell: &[],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: false,
            notes: &[
                "goose has no AI of its own. You choose who provides it, and sign in there, when \
                 you open goose in a terminal for the first time.",
            ],
        },
        AcpTool::Qwen => Tool {
            kind: tool,
            start: &["--acp"],
            ask_modes: &["default"],
            quiet_sign_in: &[],
            shell: &["run_shell_command"],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: true,
            notes: &[
                "You sign in when you open Qwen Code in a terminal for the first time.",
                "Qwen Code does not tell zerohead what a run costs. zerohead then counts an \
                 estimate.",
            ],
        },
        AcpTool::Kimi => Tool {
            kind: tool,
            start: &["acp"],
            ask_modes: &["default"],
            quiet_sign_in: &[],
            shell: &["Bash"],
            command_is_title: false,
            title_is_name: true,
            cuts_at: None,
            without_input: WithoutInput::Texts,
            needs_sign_in: false,
            notes: &[
                "Kimi Code does not tell zerohead what a run costs. zerohead then counts an \
                 estimate.",
            ],
        },
        AcpTool::Vibe => Tool {
            kind: tool,
            start: &[],
            ask_modes: &["ask", "default"],
            quiet_sign_in: &[],
            shell: &["bash"],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: false,
            notes: &["Needs a Mistral account."],
        },
        AcpTool::Other => Tool {
            kind: tool,
            start: &[],
            ask_modes: &[],
            quiet_sign_in: &[],
            shell: &[],
            command_is_title: false,
            title_is_name: false,
            cuts_at: None,
            without_input: WithoutInput::Unknown,
            needs_sign_in: false,
            notes: &[
                "zerohead does not know this program. It cannot say who made it, what it costs \
                 or what it asks before it does something. Connect only a program you trust.",
            ],
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_the_owner_is_told_has_no_word_of_the_protocol() {
        for kind in AcpTool::ALL {
            let known = tool(kind);
            assert!(!known.notes.is_empty(), "{kind:?}");
            for note in known.notes {
                assert!(note.ends_with('.'), "{note}");
                for word in ["ACP", "MCP", "protocol", "API", "token", "JSON", "  "] {
                    assert!(!note.contains(word), "{word}: {note}");
                }
            }
        }
    }
}
