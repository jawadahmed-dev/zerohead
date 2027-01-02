//! Governed cards emitted by company runs.
pub(crate) mod page;
mod proposals;
mod validation;
pub(crate) use validation::validate;

use crate::AppState;
use crate::rpc::{self, Outcome};
use serde::Deserialize;
use serde_json::{Value, json};
use std::collections::BTreeMap;
use zerohead_core::*;
use zerohead_engine::RunContext;
use zerohead_store::CompanyDb;

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub(crate) struct Present {
    pub block: UiBlockPayload,
    #[serde(default)]
    pub wait_for_owner: bool,
}

impl Present {
    /// A task waits for the owner's answer. In a chat he answers when he likes.
    pub fn connect_app(app: &zerohead_connectors::ApprovedApp, reason: String, wait: bool) -> Self {
        Self {
            block: UiBlockPayload::ConnectApp {
                app: app.slug.to_owned(),
                name: app.name.to_owned(),
                reason,
            },
            wait_for_owner: wait,
        }
    }

    /// The tasks a card names. What is said in another conversation is not shown on a card either.
    pub fn block_tasks(&self) -> Vec<TaskId> {
        match &self.block {
            UiBlockPayload::EntitySnapshot { refs, .. } => refs
                .iter()
                .filter_map(|named| match named {
                    EntityRef::Task { id } => Some(id.clone()),
                    _ => None,
                })
                .collect(),
            UiBlockPayload::ActionProposal { operations, .. } => operations
                .iter()
                .filter_map(|operation| match operation {
                    ProposedAction::UpdateTask { task_id, .. } => Some(task_id.clone()),
                    _ => None,
                })
                .collect(),
            _ => Vec::new(),
        }
    }
}

pub(crate) fn present(
    state: &AppState,
    db: &CompanyDb,
    ctx: &RunContext,
    task: &Task,
    mut args: Present,
    id: UiBlockId,
) -> Outcome<UiBlockId> {
    validation::validate(&mut args.block)?;
    let chat = task.kind == TaskKind::Chat;
    let can_wait = matches!(
        args.block.kind(),
        UiBlockKind::DecisionCard | UiBlockKind::ConnectApp
    );
    if args.wait_for_owner && (chat || !can_wait) {
        return Err(
            RpcError::invalid("wait_for_owner requires a decision_card on a work task.").into(),
        );
    }
    let mut b = UiBlockRecord {
        id,
        company_id: ctx.company_id.clone(),
        run_id: ctx.run_id.clone(),
        agent_id: ctx.agent_id.clone(),
        task_id: (!chat).then(|| task.id.clone()),
        assistant_thread_id: chat.then(|| task.id.clone()),
        comment_id: None,
        assistant_message_id: None,
        inbox_item_id: None,
        kind: args.block.kind(),
        status: UiBlockStatus::Active,
        payload: args.block,
        state_hash: None,
        resolution: None,
        created_at: now_ms(),
        resolved_at: None,
    };
    let hashes = prepare(
        db,
        &mut b,
        proposals::Origin::Agent,
        zerohead_engine::time_zone::name(&state.engine.time_zone()),
    )?;
    if let Some(flag) = db.insert_ui_block(&mut b, &hashes, args.wait_for_owner)? {
        state.engine.publish(
            &ctx.company_id,
            Event::InboxUpdated {
                item: Box::new(flag.item),
            },
        );
        if let Some(task) = flag.blocked_task {
            state
                .engine
                .publish(&ctx.company_id, Event::TaskUpdated { task });
        }
    }
    let id = b.id.clone();
    state.engine.publish(
        &ctx.company_id,
        Event::UiBlockCreated { block: Box::new(b) },
    );
    Ok(id)
}

pub(crate) fn list(state: &AppState, p: UiBlocksListParams) -> Outcome<Vec<UiBlockRecord>> {
    Ok(state.store.company(&p.company_id)?.list_ui_blocks(&p)?)
}

fn updated(state: &AppState, b: &UiBlockRecord) {
    state.engine.publish(
        &b.company_id,
        Event::UiBlockUpdated {
            block: Box::new(b.clone()),
        },
    );
}

pub(crate) fn toggle(state: &AppState, p: UiBlocksToggleCheckParams) -> Outcome<UiBlockRecord> {
    let b = state.store.company(&p.company_id)?.toggle_ui_check(&p)?;
    updated(state, &b);
    Ok(b)
}

fn reply(state: &AppState, db: &CompanyDb, b: &UiBlockRecord, text: &str) -> Outcome<()> {
    let c = &b.company_id;
    // Generated owner replies are literal text. Never interpret a field as a slash command.
    if let Some(item) = &b.inbox_item_id {
        let answer =
            db.answer_inbox_item_and_ui_block(item, None, Some(text), now_ms(), Some(b))?;
        rpc::publish_answer(state, c, &answer);
    } else if let Some(thread) = &b.assistant_thread_id {
        let (task, comment) =
            db.send_chat_message_with_invocation_and_ui_block(thread, text, None, Some(b))?;
        state.engine.publish(c, Event::TaskUpdated { task });
        state.engine.publish(c, Event::CommentCreated { comment });
    } else if let Some(task) = &b.task_id {
        let (comment, prop, _) = db.add_ui_answer(task, text, b)?;
        state.engine.publish(c, Event::CommentCreated { comment });
        if let Some(prop) = prop {
            state.engine.publish(
                c,
                Event::CommentCreated {
                    comment: prop.copied_comment,
                },
            );
            state.engine.publish(
                c,
                Event::TaskUpdated {
                    task: prop.source_task,
                },
            );
        }
    } else {
        return Err(RpcError::conflict("Card has no conversation.").into());
    }
    Ok(())
}

/// What the owner says when he goes on after connecting an app. The card's word for it is never
/// enough: the app has to be connected and on.
fn connected_words(db: &CompanyDb, payload: &UiBlockPayload) -> Outcome<String> {
    let UiBlockPayload::ConnectApp { app, name, .. } = payload else {
        return Err(RpcError::invalid("Expected an app to connect.").into());
    };
    if !db
        .list_connectors()?
        .iter()
        .any(|connector| is_connected(connector, app))
    {
        return Err(RpcError::conflict(format!("{name} is not connected yet.")).into());
    }
    Ok(format!("{name} is connected. Please go on."))
}

/// Whether bots can use `app` through this connector, if it is given to them.
pub(crate) fn is_connected(connector: &Connector, app: &str) -> bool {
    connector.enabled
        && connector.composio.as_ref().is_some_and(|composio| {
            composio.toolkit.eq_ignore_ascii_case(app)
                && composio.account_status == ComposioAccountStatus::Active
        })
}

pub(crate) fn resolve(
    state: &AppState,
    p: UiBlocksResolveParams,
) -> Outcome<UiBlocksResolveResult> {
    let db = state.store.company(&p.company_id)?;
    let (mut b, hashes) = db.ui_block(&p.block_id)?;
    if b.kind == UiBlockKind::Page {
        return Err(RpcError::invalid("A page cannot take an answer.").into());
    }
    if b.status == UiBlockStatus::Active {
        let (resolution, message) = match p.action {
            UiBlockAction::Dismiss => (
                UiBlockResolution::Dismiss,
                b.inbox_item_id
                    .as_ref()
                    .map(|_| "I dismissed this question without choosing an answer.".to_owned()),
            ),
            UiBlockAction::Submit if b.kind == UiBlockKind::ConnectApp => {
                let text = connected_words(&db, &b.payload)?;
                let answers = DecisionAnswers(Default::default());
                (UiBlockResolution::Submit { answers }, Some(text))
            }
            UiBlockAction::Submit => {
                let (r, text) = validation::answer(&b.payload, p.answers)?;
                (r, Some(text))
            }
            UiBlockAction::Apply => {
                match proposals::apply(state, &db, &b, hashes, &p, proposals::Origin::Agent)? {
                    Ok(result) => (UiBlockResolution::Apply { result }, None),
                    Err(drift) => {
                        return Ok(UiBlocksResolveResult {
                            block: b,
                            drifted: true,
                            drift: Some(drift),
                        });
                    }
                }
            }
        };
        b.resolution = Some(resolution);
        b.status = if p.action == UiBlockAction::Dismiss {
            UiBlockStatus::Dismissed
        } else {
            UiBlockStatus::Resolved
        };
        b.resolved_at = Some(now_ms());
        if let Some(message) = message {
            reply(state, &db, &b, &message)?;
        } else {
            db.finish_ui_block(&b)?;
        }
        updated(state, &b);
    }
    Ok(UiBlocksResolveResult {
        block: b,
        drifted: false,
        drift: None,
    })
}

fn prepare(
    db: &CompanyDb,
    b: &mut UiBlockRecord,
    origin: proposals::Origin,
    owner_zone: &str,
) -> Outcome<proposals::Hashes> {
    // A change in Settings between showing a plan and applying it must not move a routine.
    if let UiBlockPayload::ActionProposal { operations, .. } = &mut b.payload {
        for op in operations {
            if let ProposedAction::CreateRoutine { time_zone, .. } = op {
                let zone =
                    zerohead_engine::time_zone::named(time_zone.as_deref().unwrap_or(owner_zone))?;
                *time_zone = Some(zerohead_engine::time_zone::name(&zone).to_owned());
            }
        }
    }
    let (hashes, notes) = proposals::snapshot(db, b, origin)?;
    if hashes.values().any(String::is_empty) {
        return Err(RpcError::invalid("Unknown company reference.").into());
    }
    if let UiBlockPayload::ActionProposal { impact_notes, .. } = &mut b.payload {
        *impact_notes = notes;
        b.state_hash = Some(proposals::hash(&hashes));
        validation::size(&b.payload)?;
    }
    Ok(hashes)
}

/// Kept only by the requesting connection. Never put these cards into
/// company lists, broadcasts, Inbox or the general ui_blocks.resolve path.
pub(crate) struct Plan {
    pub block: UiBlockRecord,
    hashes: proposals::Hashes,
}
impl Plan {
    pub fn new(
        db: &CompanyDb,
        company: &CompanyId,
        turn: &RunId,
        mut payload: UiBlockPayload,
        owner_zone: &str,
    ) -> Outcome<Self> {
        validation::validate(&mut payload)?;
        match &payload {
            UiBlockPayload::EntitySnapshot { .. } | UiBlockPayload::MetricTable { .. } => {}
            UiBlockPayload::ActionProposal { .. } => {}
            _ => return Err(RpcError::invalid("Unsupported operator card.").into()),
        }
        let mut block = UiBlockRecord {
            id: UiBlockId::new(),
            company_id: company.clone(),
            run_id: turn.clone(),
            agent_id: "operator".into(),
            task_id: None,
            assistant_thread_id: None,
            comment_id: None,
            assistant_message_id: None,
            inbox_item_id: None,
            kind: payload.kind(),
            status: UiBlockStatus::Active,
            payload,
            state_hash: None,
            resolution: None,
            created_at: now_ms(),
            resolved_at: None,
        };
        let hashes = prepare(db, &mut block, proposals::Origin::Operator, owner_zone)?;
        Ok(Self { block, hashes })
    }

    pub fn apply(
        &mut self,
        state: &AppState,
        p: OperatorApplyPlanParams,
    ) -> Outcome<UiBlocksResolveResult> {
        let b = &mut self.block;
        if b.kind != UiBlockKind::ActionProposal
            || p.company_id != b.company_id
            || p.plan_id != b.id
        {
            return Err(RpcError::not_found("Plan").into());
        }
        let db = state.store.company(&p.company_id)?;
        if b.status == UiBlockStatus::Active {
            let params = UiBlocksResolveParams {
                company_id: p.company_id,
                block_id: p.plan_id,
                action: UiBlockAction::Apply,
                answers: None,
                selected_op_indices: Some(p.selected_op_indices),
                force_on_drift: p.force_on_drift,
            };
            match proposals::apply(
                state,
                &db,
                b,
                self.hashes.clone(),
                &params,
                proposals::Origin::Operator,
            )? {
                Ok(result) => {
                    b.resolution = Some(UiBlockResolution::Apply { result });
                    b.status = UiBlockStatus::Resolved;
                    b.resolved_at = Some(now_ms());
                }
                Err(drift) => {
                    return Ok(UiBlocksResolveResult {
                        block: b.clone(),
                        drifted: true,
                        drift: Some(drift),
                    });
                }
            }
        }
        Ok(UiBlocksResolveResult {
            block: b.clone(),
            drifted: false,
            drift: None,
        })
    }
}
