//! Notices over `/ws` (`plan/55` §13, `notices.listen`): the alerts and live statuses that
//! `push.rs` and `live.rs` decide, for a program on this computer that has no push. This module
//! decides nothing and wakes nothing: it only passes on what they send.

use std::collections::{HashMap, VecDeque};
use std::sync::{Arc, Mutex, MutexGuard};

use tokio::sync::broadcast;
use tokio::sync::broadcast::error::RecvError;
use zerohead_core::{CompanyId, DeviceId, LiveState, NoticePosted};

/// How many notices a slow connection may be behind before it is closed.
const BACKLOG: usize = 256;

pub(crate) struct Notices {
    /// The last live status of each company, for a connection that starts to listen.
    live: Mutex<HashMap<CompanyId, NoticePosted>>,
    posted: broadcast::Sender<Posted>,
    /// The device of each connection that listens.
    listeners: Arc<Mutex<Vec<DeviceId>>>,
}

/// A notice, and the one device it is for (a test) or everyone.
type Posted = (Option<DeviceId>, NoticePosted);

impl Default for Notices {
    fn default() -> Self {
        Self {
            live: Mutex::default(),
            posted: broadcast::channel(BACKLOG).0,
            listeners: Arc::default(),
        }
    }
}

impl Notices {
    /// An alert that also goes to every push subscription.
    pub(crate) fn alert(&self, title: String, body: String, navigate: String) {
        let alert = NoticePosted::Alert {
            title,
            body,
            navigate,
        };
        let _ = self.posted.send((None, alert));
    }

    /// A test alert for one device. `false` when nothing of that device listens.
    pub(crate) fn test(&self, device: &DeviceId) -> bool {
        let listens = self.listens(device);
        if listens {
            let alert = NoticePosted::Alert {
                title: "zerohead".into(),
                body: "This is a test. Notifications work on this device.".into(),
                navigate: "/".into(),
            };
            let _ = self.posted.send((Some(device.clone()), alert));
        }
        listens
    }

    pub(crate) fn listens(&self, device: &DeviceId) -> bool {
        listeners(&self.listeners).contains(device)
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
            let _ = self.posted.send((None, notice));
        }
    }

    pub(crate) fn listen(&self, device: DeviceId) -> Listening {
        listeners(&self.listeners).push(device.clone());
        let live = self.lock();
        Listening {
            first: live.values().cloned().collect(),
            posted: self.posted.subscribe(),
            device,
            listeners: self.listeners.clone(),
        }
    }

    fn lock(&self) -> MutexGuard<'_, HashMap<CompanyId, NoticePosted>> {
        self.live.lock().unwrap_or_else(|error| error.into_inner())
    }
}

/// One connection's notices: the live status of every company, then everything new.
pub(crate) struct Listening {
    first: VecDeque<NoticePosted>,
    posted: broadcast::Receiver<Posted>,
    device: DeviceId,
    listeners: Arc<Mutex<Vec<DeviceId>>>,
}

fn listeners(list: &Mutex<Vec<DeviceId>>) -> MutexGuard<'_, Vec<DeviceId>> {
    list.lock().unwrap_or_else(|error| error.into_inner())
}

impl Drop for Listening {
    fn drop(&mut self) {
        let mut list = listeners(&self.listeners);
        if let Some(at) = list.iter().position(|device| *device == self.device) {
            list.swap_remove(at);
        }
    }
}

impl Listening {
    /// Cancel safe, so it can be a branch of `select!`.
    async fn next(&mut self) -> Result<Posted, RecvError> {
        if let Some(notice) = self.first.pop_front() {
            return Ok((None, notice));
        }
        loop {
            let (only, notice) = self.posted.recv().await?;
            if only.as_ref().is_none_or(|device| *device == self.device) {
                return Ok((only, notice));
            }
        }
    }
}

/// The next notice of a connection, with its device when it is for that one only. Never, for one that does not listen.
pub(crate) async fn next(listening: &mut Option<Listening>) -> Result<Posted, RecvError> {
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
        let mut listening = notices.listen(DeviceId::from("one"));
        working(&notices, "a", "two");
        working(&notices, "a", "three");
        for expected in ["two", "three"] {
            let (None, NoticePosted::Live { body, .. }) = listening.next().await.unwrap() else {
                panic!("not a live status")
            };
            assert_eq!(body, expected);
        }
        assert!(listening.first.is_empty() && listening.posted.is_empty());
    }

    #[tokio::test]
    async fn a_test_goes_to_its_own_device_and_only_while_that_one_listens() {
        let notices = Notices::default();
        let (one, two) = (DeviceId::from("one"), DeviceId::from("two"));
        let mut first = notices.listen(one.clone());
        let mut second = notices.listen(two.clone());
        assert!(notices.test(&one));
        working(&notices, "a", "all");
        assert_eq!(first.next().await.unwrap().0, Some(one.clone()));
        assert_eq!(second.next().await.unwrap().0, None);
        drop(first);
        assert!(!notices.test(&one) && notices.listens(&two));
    }
}
