//! Desktop notices and encrypted phone notifications through Connect.

use std::collections::HashMap;

use serde_json::json;
use tokio::sync::broadcast;
use zerohead_core::{
    AgentId, BudgetIncidentKind, CompanyId, DeviceId, Event, Purpose, Run, RunStatus, enum_str,
    now_ms,
};
use zerohead_engine::Published;

use crate::AppState;
use crate::rpc;

/// A push payload is limited to about 4 KB, so the text in it is kept short.
const MAX_NOTICE_CHARS: usize = 200;
/// What fits in `MAX_DATA_CHARS` of `connect/src/push/fcm.ts` once it is encrypted and in base64.
const MAX_LIVE_BYTES: usize = 2_700;
/// At most one push for failed or timed-out runs per agent in this long.
const FAILURE_PUSH_WINDOW_MS: i64 = 60 * 60 * 1000;

/// Keeps a failing agent from pushing once per failed run. The first failure pushes; the ones
/// that follow within the hour are counted; the first one after the hour pushes again and says
/// how many were held.
#[derive(Default)]
pub(crate) struct FailureLimiter {
    agents: HashMap<AgentId, (i64, u32)>,
}

impl FailureLimiter {
    /// `Some(n)`: push now, with `n` failures held since the last push. `None`: hold this one.
    fn admit(&mut self, agent: &AgentId, now: i64) -> Option<u32> {
        let Some((pushed_at, held)) = self.agents.get_mut(agent) else {
            self.agents.insert(agent.clone(), (now, 0));
            return Some(0);
        };
        if now.saturating_sub(*pushed_at) >= FAILURE_PUSH_WINDOW_MS {
            let missed = std::mem::take(held);
            *pushed_at = now;
            Some(missed)
        } else {
            *held += 1;
            None
        }
    }
}

#[derive(Clone)]
pub(crate) struct Notice {
    pub title: String,
    pub body: String,
    pub navigate: String,
}

pub(crate) async fn listen(state: AppState, mut events: broadcast::Receiver<Published>) {
    loop {
        tokio::select! {
            () = state.shutdown.cancelled() => break,
            received = events.recv() => {
                match received {
                    Ok(published) => {
                        if let Some(notice) = notice_for(&state, &published.company_id, &published.event) {
                            send_notice(&state, notice);
                        }
                    }
                    Err(broadcast::error::RecvError::Lagged(missed)) => {
                        tracing::warn!(missed, "the push listener fell behind and dropped events; some notifications were not sent");
                        continue;
                    }
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
        }
    }
}

/// Whether how a run ended is told as the end of the work of a chat (`live.rs`), or belongs to a
/// chat of a bot the owner muted.
fn told_in_chat(state: &AppState, company: &CompanyId, run: &Run) -> bool {
    let Some(task) = &run.task_id else {
        return false;
    };
    let told = state.store.company(company).and_then(|db| {
        Ok(db.is_handed_off(task)?
            || db.part_with_agent(&run.id)?
            || (run.purpose == Some(Purpose::Chat)
                && db.bot_chats_on()?
                && (db.bot(&run.agent_id)?.muted || db.answers_task_result(&run.id)?)))
    });
    told.unwrap_or_else(|error| {
        tracing::warn!(%error, "could not tell whether a run belongs to a chat");
        false
    })
}

/// Whether the owner is told that this run failed. Not when only its time was over and its work can
/// go on.
fn told_as_failed(state: &AppState, company: &CompanyId, run: &Run) -> bool {
    run.status != RunStatus::TimedOut
        || state
            .store
            .company(company)
            .and_then(|db| db.is_told_as_failed(&run.id))
            .unwrap_or(true)
}

fn notice_for(state: &AppState, company: &CompanyId, event: &Event) -> Option<Notice> {
    match event {
        Event::ApprovalRequested { approval } => {
            let in_chat = state.store.company(company).ok().and_then(|db| {
                let agent = db.get_agent(&approval.agent_id).ok()?;
                let (task, run) = (approval.task_id.as_ref(), Some(&approval.run_id));
                crate::live::asked_in_chat(&db, &agent.name, task, run, Some(&approval.id))
            });
            Some(Notice {
                title: "Approval needed".into(),
                body: in_chat.map_or_else(|| approval.title.clone(), |(body, _)| body),
                navigate: format!("/approvals/{}", approval.id),
            })
        }
        // A summary that failed takes nothing from the owner. Its chat shows it.
        Event::RunFinished { run } if run.purpose == Some(Purpose::Summary) => None,
        Event::RunFinished { run } if told_in_chat(state, company, run) => None,
        // Its work goes on, or the owner is asked whether it should (`live.rs`).
        Event::RunFinished { run } if !told_as_failed(state, company, run) => None,
        Event::RunFinished { run } => {
            let title = match run.status {
                RunStatus::Failed => "Run failed",
                RunStatus::TimedOut => "Ran out of time",
                _ => return None,
            };
            let card = run.task_id.as_ref().and_then(|task| {
                let db = state.store.company(company).ok()?;
                crate::live::card_link(&db, task)
            });
            let navigate = card.unwrap_or_else(|| format!("/runs/{}", run.id));
            let held = state
                .run_failures
                .lock()
                .unwrap_or_else(|error| error.into_inner())
                .admit(&run.agent_id, now_ms())?;
            let body = run
                .error
                .as_deref()
                .and_then(|error| error.lines().find(|line| !line.trim().is_empty()))
                .unwrap_or("The run did not finish.");
            let body = failure_body(body, held);
            Some(Notice {
                title: title.into(),
                body,
                navigate,
            })
        }
        Event::BudgetFaultRaised { .. } => Some(Notice {
            title: "Spend could not be recorded".into(),
            body: "Runs are held in a company until you acknowledge it.".into(),
            navigate: "/budgets".into(),
        }),
        Event::BudgetIncident { incident } => {
            let body = match incident.kind {
                BudgetIncidentKind::Warning => {
                    format!("Spending passed the warning line in {}.", incident.month)
                }
                BudgetIncidentKind::Stop => {
                    format!("Spending reached the monthly limit in {}.", incident.month)
                }
                BudgetIncidentKind::Blocked => {
                    format!("A run was not started in {}.", incident.month)
                }
            };
            Some(Notice {
                title: "Budget incident".into(),
                body,
                navigate: "/budgets".into(),
            })
        }
        Event::UsageLimited {
            adapter,
            label,
            used_pct,
            resets_at,
        } => {
            let fingerprint = usage_fingerprint(label, *used_pct, resets_at);
            let key = enum_str(adapter).to_owned();
            let mut notices = state
                .usage_notices
                .lock()
                .unwrap_or_else(|error| error.into_inner());
            if notices.get(&key) == Some(&fingerprint) {
                return None;
            }
            notices.insert(key, fingerprint);
            Some(Notice {
                title: "Usage limit".into(),
                body: format!("{} {label} is full.", enum_str(adapter)),
                navigate: "/usage".into(),
            })
        }
        Event::UsageCleared { adapter } => {
            state
                .usage_notices
                .lock()
                .unwrap_or_else(|error| error.into_inner())
                .remove(enum_str(adapter).as_str());
            None
        }
        _ => None,
    }
}

/// At most `max` characters, ending in an ellipsis when cut.
fn short_to(text: &str, max: usize) -> String {
    if text.chars().count() <= max {
        return text.to_owned();
    }
    if max == 0 {
        return String::new();
    }
    let cut: String = text.chars().take(max - 1).collect();
    format!("{cut}…")
}

/// At most [`MAX_NOTICE_CHARS`] characters, ending in an ellipsis when cut.
pub(crate) fn short(text: &str) -> String {
    short_to(text, MAX_NOTICE_CHARS)
}

/// The lines of a live status, cut like [`short`] but at 600 characters.
pub(crate) fn short_live(text: &str) -> String {
    short_to(text, 600)
}

/// Formats a run-failure notice body so a long error line never clips the suppressed-failure count.
fn failure_body(error_line: &str, held: u32) -> String {
    let suffix = match held {
        0 => return short(error_line),
        1 => " (1 more failed run since the last notice.)".to_owned(),
        n => format!(" ({n} more failed runs since the last notice.)"),
    };
    let room = MAX_NOTICE_CHARS.saturating_sub(suffix.chars().count());
    format!("{}{suffix}", short_to(error_line, room))
}

fn usage_fingerprint(label: &str, used_pct: f32, resets_at: &Option<i64>) -> String {
    match resets_at {
        Some(at) => format!("{label}|{used_pct}|{at}"),
        None => format!("{label}|{used_pct}|none"),
    }
}

/// An alert (approval, failure, question, …) goes to every subscription. The live notification
/// goes only to devices that asked for it.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Audience {
    Everyone,
    LiveOnly,
}

/// Sends `notice` to every subscription, or only `only_device` when set.
fn deliver(state: &AppState, notice: &Notice, only_device: Option<&DeviceId>) {
    let payload = json!({
        "web_push": 8030,
        "notification": {
            "title": short(&notice.title),
            "body": short(&notice.body),
            "navigate": notice.navigate,
        }
    })
    .to_string();
    deliver_payload(state, &payload, Audience::Everyone, only_device);
}

/// The live notification (`plan/27`): a plain payload the phone shows, replaces or
/// closes. `silent` and `renotify: false` keep the replacement quiet. It never wakes a run.
pub(crate) fn deliver_live(
    state: &AppState,
    company_id: &zerohead_core::CompanyId,
    close: bool,
    title: &str,
    body: &str,
    navigate: &str,
    card: Option<&crate::live_card::Card>,
) {
    let tag = format!("live:{company_id}");
    let payload = if close {
        json!({ "live": true, "tag": tag, "close": true }).to_string()
    } else {
        let plain = json!({
            "live": true,
            "tag": tag,
            "silent": true,
            "renotify": false,
            "notification": {
                "title": short(title),
                "body": short_live(body),
                "navigate": navigate,
            }
        });
        with_card(plain, card)
    };
    deliver_payload(state, &payload, Audience::LiveOnly, None);
}

/// The card goes along where there is room for it. A message that is too long would reach the phone
/// without its words.
fn with_card(plain: serde_json::Value, card: Option<&crate::live_card::Card>) -> String {
    let words = plain.to_string();
    let Some(card) = card else { return words };
    let mut whole = plain;
    whole["card"] = json!(card);
    let whole = whole.to_string();
    if whole.len() > MAX_LIVE_BYTES {
        words
    } else {
        whole
    }
}

/// One alert, to every program that listens and every subscription. A failed send is logged and
/// changes nothing. Call it on the runtime: the push goes out on a thread of its own, because a
/// slow push service must not hold up the next event.
pub(crate) fn send_notice(state: &AppState, notice: Notice) {
    state.notices.alert(
        short(&notice.title),
        short(&notice.body),
        notice.navigate.clone(),
    );
    let state = state.clone();
    drop(tokio::task::spawn_blocking(move || {
        deliver(&state, &notice, None);
    }));
}

/// Sends `payload` to the subscriptions in `audience`.
fn deliver_payload(
    state: &AppState,
    payload: &str,
    audience: Audience,
    only_device: Option<&DeviceId>,
) {
    let subscriptions = match state.store.list_push_subscriptions() {
        Ok(subscriptions) => subscriptions,
        Err(error) => {
            tracing::error!(%error, "could not list push subscriptions");
            return;
        }
    };
    let subscriptions: Vec<_> = subscriptions
        .into_iter()
        .filter(|subscription| only_device.is_none_or(|device| subscription.device_id == *device))
        .filter(|subscription| audience != Audience::LiveOnly || subscription.live)
        .collect();
    if subscriptions.is_empty() {
        return;
    }
    // Old local subscriptions are inert. Never deliver to an endpoint from the database.
    let connect_devices = match crate::connect::connect_device_ids(state) {
        Ok(devices) => devices,
        Err(error) => {
            tracing::error!(%error, "could not list devices; this notification was not sent");
            return;
        }
    };
    for subscription in subscriptions {
        // A Connect device's notification goes through the service, encrypted here.
        if let Some(connect_device_id) = connect_devices.get(&subscription.device_id) {
            crate::connect::push(
                state,
                connect_device_id,
                &subscription,
                payload.as_bytes(),
                audience,
            );
        }
    }
}

pub(crate) fn subscribe(
    state: &AppState,
    device: &DeviceId,
    params: zerohead_core::PushSubscribeParams,
) -> rpc::Outcome<zerohead_core::PushLiveResult> {
    let subscription = params.subscription;
    crate::connect::check_push_subscription(state, device, &subscription)?;
    state
        .store
        .upsert_push_subscription(device, &subscription, params.live)?;
    Ok(live_result(state, &subscription.endpoint))
}

pub(crate) fn set_live(
    state: &AppState,
    device: &DeviceId,
    params: zerohead_core::PushSetLiveParams,
) -> rpc::Outcome<zerohead_core::PushLiveResult> {
    let changed = state.store.set_device_push_live(device, params.live)?;
    if changed == 0 {
        return Err(
            zerohead_core::RpcError::invalid("this device has no push subscription").into(),
        );
    }
    Ok(zerohead_core::PushLiveResult { live: params.live })
}

fn live_result(state: &AppState, endpoint: &str) -> zerohead_core::PushLiveResult {
    let live = state
        .store
        .list_push_subscriptions()
        .ok()
        .and_then(|rows| rows.into_iter().find(|row| row.endpoint == endpoint))
        .is_some_and(|row| row.live);
    zerohead_core::PushLiveResult { live }
}

pub(crate) fn unsubscribe(
    state: &AppState,
    device: &DeviceId,
    params: zerohead_core::PushUnsubscribeParams,
) -> rpc::Outcome<zerohead_core::rpc::Empty> {
    state
        .store
        .delete_push_subscriptions(device, params.endpoint.as_deref())?;
    Ok(zerohead_core::rpc::Empty {})
}

pub(crate) fn test(state: &AppState, device: &DeviceId) -> rpc::Outcome<zerohead_core::rpc::Empty> {
    let has_one = state
        .store
        .list_push_subscriptions()?
        .into_iter()
        .any(|subscription| subscription.device_id == *device);
    if !has_one {
        return Err(
            zerohead_core::RpcError::invalid("this device has no push subscription").into(),
        );
    }
    // Queued, like every other push: a slow push service must not hold up the reply.
    let state = state.clone();
    let device = device.clone();
    drop(tokio::task::spawn_blocking(move || {
        deliver(
            &state,
            &Notice {
                title: "Test".into(),
                body: "Push is working.".into(),
                navigate: "/".into(),
            },
            Some(&device),
        );
    }));
    Ok(zerohead_core::rpc::Empty {})
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_card_goes_along_only_where_it_fits() {
        use crate::live_card::{Card, CardState};
        let card = Card {
            state: CardState::Working,
            title: "Bo is writing".into(),
            text: String::new(),
            face: None,
            done: 3,
            going: 1,
            needs: 0,
            steps: None,
        };
        let words = |body: &str| json!({ "notification": { "body": body } });
        let sent = with_card(words("short"), Some(&card));
        let sent: serde_json::Value = serde_json::from_str(&sent).unwrap();
        assert_eq!(
            sent["card"],
            json!({ "state": "working", "title": "Bo is writing", "done": 3, "going": 1, "needs": 0 })
        );
        let long = words(&"語".repeat(880));
        assert_eq!(with_card(long.clone(), Some(&card)), long.to_string());
    }

    #[test]
    fn run_failures_push_once_an_hour_per_agent_and_the_next_push_counts_the_rest() {
        let mut limiter = FailureLimiter::default();
        let ada = AgentId::from("ada");
        let bea = AgentId::from("bea");
        let hour = FAILURE_PUSH_WINDOW_MS;
        assert_eq!(limiter.admit(&ada, 1_000), Some(0));
        assert_eq!(limiter.admit(&ada, 2_000), None);
        assert_eq!(limiter.admit(&ada, 1_000 + hour - 1), None);
        assert_eq!(
            limiter.admit(&bea, 3_000),
            Some(0),
            "another agent has its own hour"
        );
        assert_eq!(limiter.admit(&ada, 1_000 + hour), Some(2), "two were held");
        assert_eq!(limiter.admit(&ada, 1_000 + hour + 1), None);
        assert_eq!(limiter.admit(&ada, 1_000 + 2 * hour), Some(1));
    }

    #[test]
    fn a_long_error_line_keeps_the_suppressed_failure_count() {
        let long = "x".repeat(250);
        let one = short(&failure_body(&long, 1));
        assert!(one.chars().count() <= MAX_NOTICE_CHARS, "{one}");
        assert!(
            one.ends_with(" (1 more failed run since the last notice.)"),
            "{one}"
        );

        let many = short(&failure_body(&long, 4));
        assert!(many.chars().count() <= MAX_NOTICE_CHARS, "{many}");
        assert!(
            many.ends_with(" (4 more failed runs since the last notice.)"),
            "{many}"
        );
        assert!(many.contains('…'), "{many}");
    }
}
