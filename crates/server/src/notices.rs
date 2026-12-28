//! Notices over `/ws` (`plan/54` §13, `notices.listen`): the alerts and live statuses that
//! `push.rs` and `live.rs` decide, for a program on this computer that has no push. This module
//! decides nothing and wakes nothing: it only passes on what they send.

use std::collections::{HashMap, VecDeque};
use std::sync::{Mutex, MutexGuard};

use tokio::sync::broadcast;
use tokio::sync::broadcast::error::RecvError;
use zerohead_core::{CompanyId, LiveState, NoticePosted};

/// How many notices a slow connection may be behind before it is closed.
const BACKLOG: usize = 256;

pub(crate) struct Notices {
    /// The last live status of each company, for a connection that starts to listen.
    live: Mutex<HashMap<CompanyId, NoticePosted>>,
    posted: broadcast::Sender<NoticePosted>,
}

impl Default for Notices {
    fn default() -> Self {
        Self {
            live: Mutex::default(),
            posted: broadcast::channel(BACKLOG).0,
        }
    }
}

impl Notices {
    /// An alert that also goes to every push subscription.
    pub(crate) fn alert(&self, title: String, body: String, navigate: String) {
        let _ = self.posted.send(NoticePosted::Alert {
            title,
            body,
            navigate,
        });
    }

    /// The live status of a company. Told only when it is not what was told last.
    pub(crate) fn live(
        &self,
        company: &CompanyId,
        state: LiveState,
        title: String,
        body: String,
        navigate: String,
    ) {
        let notice = NoticePosted::Live {
            company_id: company.clone(),
            state,
            title,
            body,
            navigate,
        };
        // Held while it is sent, so a new listener gets this status once: in its first ones or as
        // a change, never neither.
        let mut live = self.lock();
        if live.get(company) != Some(&notice) {
            live.insert(company.clone(), notice.clone());
            let _ = self.posted.send(notice);
        }
    }

    pub(crate) fn listen(&self) -> Listening {
        let live = self.lock();
        Listening {
            first: live.values().cloned().collect(),
            posted: self.posted.subscribe(),
        }
    }

    fn lock(&self) -> MutexGuard<'_, HashMap<CompanyId, NoticePosted>> {
        self.live.lock().unwrap_or_else(|error| error.into_inner())
    }
}

/// One connection's notices: the live status of every company, then everything new.
pub(crate) struct Listening {
    first: VecDeque<NoticePosted>,
    posted: broadcast::Receiver<NoticePosted>,
}

impl Listening {
    /// Cancel safe, so it can be a branch of `select!`.
    async fn next(&mut self) -> Result<NoticePosted, RecvError> {
        match self.first.pop_front() {
            Some(notice) => Ok(notice),
            None => self.posted.recv().await,
        }
    }
}

/// The next notice of a connection. Never, for one that does not listen.
pub(crate) async fn next(listening: &mut Option<Listening>) -> Result<NoticePosted, RecvError> {
    match listening {
        Some(listening) => listening.next().await,
        None => std::future::pending().await,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn working(notices: &Notices, company: &str, body: &str) {
        notices.live(
            &CompanyId::from(company),
            LiveState::Working,
            "One agent is at work".into(),
            body.into(),
            "/".into(),
        );
    }

    #[tokio::test]
    async fn a_listener_gets_each_company_once_then_only_changes() {
        let notices = Notices::default();
        working(&notices, "a", "one");
        working(&notices, "a", "two");
        let mut listening = notices.listen();
        working(&notices, "a", "two");
        working(&notices, "a", "three");
        for expected in ["two", "three"] {
            let NoticePosted::Live { body, .. } = listening.next().await.unwrap() else {
                panic!("not a live status")
            };
            assert_eq!(body, expected);
        }
        assert!(listening.first.is_empty() && listening.posted.is_empty());
    }
}
