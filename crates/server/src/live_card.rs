//! What the live notification of a phone is drawn from (`plan/27` §10): who is at the front of it,
//! its words, and today's work as a bar. It travels beside the plain words, which a phone that does
//! not know it shows instead. Work is said in fixed words, never by what was written.

use serde::Serialize;
use zerohead_core::{AgentId, BotColor, BotShape, TaskId, WorkStep};

use crate::live::{capitalize, clip, count_word};

const NAME_CHARS: usize = 40;

#[derive(Clone, Serialize)]
pub(crate) struct Card {
    pub state: CardState,
    pub title: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub text: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub face: Option<Face>,
    /// Tasks that were finished today.
    pub done: usize,
    /// Agents at work.
    pub going: usize,
    /// What waits for the owner.
    pub needs: usize,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub steps: Option<Steps>,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum CardState {
    Working,
    Needs,
    Budget,
    Stopped,
}

/// The character: its look, and what it does where it works.
#[derive(Clone, Serialize)]
pub(crate) struct Face {
    pub id: AgentId,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub shape: Option<BotShape>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub color: Option<BotColor>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub step: Option<WorkStep>,
}

/// The only one at work is at step `at` of `of`, counted from 1.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
pub(crate) struct Steps {
    pub at: usize,
    pub of: usize,
}

/// One agent at work.
pub(crate) struct Busy {
    pub id: AgentId,
    pub name: String,
    pub task_id: Option<TaskId>,
    pub step: Option<WorkStep>,
    pub act: Act,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Act {
    Work,
    /// It answers in a chat.
    Answer,
    SumUp,
    /// It asks another bot.
    Ask,
}

/// What waits for the owner.
pub(crate) struct Waits<'a> {
    pub count: usize,
    /// Who waits, where that is one agent: its ID and its name.
    pub agent: Option<(AgentId, String)>,
    /// What waits, counted.
    pub what: Option<&'a str>,
}

pub(crate) enum Halt {
    Budget,
    Fault,
}

/// `None` when nothing goes on and nothing waits.
pub(crate) fn card(
    halt: Option<Halt>,
    waits: Waits<'_>,
    busy: &[Busy],
    done: usize,
    steps: Option<Steps>,
    first: Option<&AgentId>,
) -> Option<Card> {
    let face = |id: &AgentId, step| Face {
        id: id.clone(),
        shape: None,
        color: None,
        step,
    };
    let (state, title, text, face) = if let Some(halt) = halt {
        let (state, why) = match halt {
            Halt::Budget => (CardState::Budget, "The company’s budget is spent."),
            Halt::Fault => (CardState::Stopped, "Spend could not be recorded."),
        };
        let face = first.map(|id| face(id, None));
        (state, "Everyone is stopped".into(), why.into(), face)
    } else if waits.count > 0 {
        let title = match &waits.agent {
            Some((_, name)) if waits.count == 1 => format!("{} is waiting on you", short(name)),
            _ if waits.count == 1 => "One thing needs you".into(),
            _ => format!("{} things need you", capitalize(&count_word(waits.count))),
        };
        let what = waits.what.map(|what| format!("{}.", capitalize(what)));
        let others = match busy.len() {
            0 => None,
            1 => Some(format!("{} keeps working.", short(&busy[0].name))),
            n => Some(format!(
                "{} agents keep working.",
                capitalize(&count_word(n))
            )),
        };
        let text: Vec<String> = [what, others].into_iter().flatten().collect();
        let face = waits.agent.as_ref().map(|(id, _)| face(id, None));
        (CardState::Needs, title, text.join(" "), face)
    } else {
        let (front, others) = busy.split_first()?;
        let text = match (others, steps) {
            ([], Some(steps)) => format!("Step {} of {}", steps.at, steps.of),
            ([], None) => String::new(),
            ([one], _) => format!("{} is working too", short(&one.name)),
            ([one, two], _) => {
                format!(
                    "{} and {} are working too",
                    short(&one.name),
                    short(&two.name)
                )
            }
            _ => format!(
                "{} others are working too",
                capitalize(&count_word(others.len()))
            ),
        };
        let title = format!("{} is {}", short(&front.name), doing(front));
        (
            CardState::Working,
            title,
            text,
            Some(face(&front.id, front.step)),
        )
    };
    Some(Card {
        state,
        title,
        text: clip(&text, 160),
        face,
        done,
        going: busy.len(),
        needs: waits.count,
        steps: steps.filter(|_| state == CardState::Working && busy.len() == 1),
    })
}

fn short(name: &str) -> String {
    clip(name, NAME_CHARS)
}

fn doing(busy: &Busy) -> &'static str {
    match busy.act {
        Act::Answer => "answering",
        Act::SumUp => "summing up older messages",
        Act::Ask => "asking another bot",
        Act::Work => match busy.step {
            Some(WorkStep::Reading) => "reading",
            Some(WorkStep::Searching) => "searching",
            Some(WorkStep::Writing) => "writing",
            Some(WorkStep::Running) => "running a command",
            Some(WorkStep::Browsing) => "using the browser",
            Some(WorkStep::LookingUp) => "looking something up",
            Some(WorkStep::UsingApp) => "using an app",
            Some(WorkStep::Remembering) => "using its memory",
            Some(WorkStep::Planning) => "planning",
            Some(WorkStep::Thinking) | None => "at work",
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn busy(name: &str, step: Option<WorkStep>) -> Busy {
        Busy {
            id: AgentId::from(name),
            name: name.into(),
            task_id: None,
            step,
            act: Act::Work,
        }
    }

    fn nothing() -> Waits<'static> {
        Waits {
            count: 0,
            agent: None,
            what: None,
        }
    }

    fn says(card: &Card) -> (&str, &str) {
        (&card.title, &card.text)
    }

    #[test]
    fn the_one_at_the_front_says_what_it_does_and_the_others_are_named_or_counted() {
        let team = [
            busy("Bo", Some(WorkStep::Writing)),
            busy("Ada", None),
            busy("Eli", None),
            busy("Cy", None),
        ];
        let of = |n: usize, steps| card(None, nothing(), &team[..n], 3, steps, None);
        assert!(of(0, None).is_none());
        let steps = Some(Steps { at: 2, of: 4 });
        let alone = of(1, steps).unwrap();
        assert_eq!(says(&alone), ("Bo is writing", "Step 2 of 4"));
        assert_eq!(alone.steps, steps);
        assert_eq!(says(&of(2, None).unwrap()).1, "Ada is working too");
        let three = of(3, steps).unwrap();
        assert_eq!(says(&three).1, "Ada and Eli are working too");
        assert_eq!((three.done, three.going, three.steps), (3, 3, None));
        assert_eq!(
            says(&of(4, None).unwrap()).1,
            "Three others are working too"
        );
        let mut answers = busy("Dee", Some(WorkStep::Reading));
        answers.act = Act::Answer;
        let card = card(None, nothing(), &[answers], 0, None, None).unwrap();
        assert_eq!(says(&card), ("Dee is answering", ""));
    }

    #[test]
    fn what_needs_the_owner_comes_before_work() {
        let dee = || Some((AgentId::from("dee"), "Dee".to_owned()));
        let waits = |count, agent, what| Waits { count, agent, what };
        let team = [busy("Bo", None), busy("Ada", None)];
        let one = card(
            None,
            waits(1, dee(), Some("1 approval waiting")),
            &team,
            0,
            None,
            None,
        )
        .unwrap();
        assert_eq!(
            says(&one),
            (
                "Dee is waiting on you",
                "1 approval waiting. Two agents keep working."
            )
        );
        assert_eq!(one.state, CardState::Needs);
        let two = card(None, waits(2, dee(), None), &team[..1], 0, None, None).unwrap();
        assert_eq!(says(&two), ("Two things need you", "Bo keeps working."));
        let nobody = card(None, waits(1, None, None), &[], 0, None, None).unwrap();
        assert_eq!(says(&nobody), ("One thing needs you", ""));
        assert!(nobody.face.is_none());
    }

    #[test]
    fn a_stop_says_why() {
        let first = AgentId::from("bo");
        let waits = || Waits {
            count: 1,
            agent: None,
            what: None,
        };
        let spent = card(Some(Halt::Budget), waits(), &[], 5, None, Some(&first)).unwrap();
        assert_eq!(
            says(&spent),
            ("Everyone is stopped", "The company’s budget is spent.")
        );
        assert_eq!(spent.state, CardState::Budget);
        assert_eq!(spent.face.unwrap().id, first);
        let fault = card(Some(Halt::Fault), waits(), &[], 5, None, None).unwrap();
        assert_eq!(fault.state, CardState::Stopped);
    }
}
