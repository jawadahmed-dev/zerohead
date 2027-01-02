//! Owner and agent paths over the actual WebSocket and bearer-scoped MCP endpoints.
mod common;
use common::{Client, HoldingAdapter, TestServer, next_run, post};
use serde_json::{Value, json};
use zerohead_core::{API_LEVEL, UI_BLOCK_BYTES, UI_BLOCKS_API_LEVEL};

async fn emit(server: &TestServer, token: &str, block: Value, wait: bool) -> Result<(), String> {
    let body = json!({
        "jsonrpc": "2.0", "id": 1, "method": "tools/call",
        "params": {"name": "present_ui", "arguments": {"block": block, "wait_for_owner": wait}}
    });
    let (status, resp) = post(&server.url("/mcp"), Some(token), body).await;
    assert_eq!(status, 200, "{resp}");
    if resp["result"]["isError"] == false {
        Ok(())
    } else {
        Err(resp.to_string())
    }
}

async fn setup(chat: bool) -> (TestServer, Client, Value, Value, Value, String) {
    const { assert!(API_LEVEL >= UI_BLOCKS_API_LEVEL && UI_BLOCKS_API_LEVEL == 64) }
    let mut specs = None;
    let server =
        TestServer::start_with(|config| specs = Some(HoldingAdapter::install(config))).await;
    let mut client = server.client().await;
    let company =
        client.ok("companies.create", json!({"name":"Cards"})).await["company"]["id"].clone();
    client
        .ok("events.subscribe", json!({"company_id":company}))
        .await;
    let agent = client
        .ok(
            "agents.create",
            json!({
                "company_id":company,"name":"Reviewer","title":"Review","adapter":"claude_code",
                "independent":chat
            }),
        )
        .await["agent"]["id"]
        .clone();
    let task = if chat {
        client.thread(&company, &agent, "Review this").await["chat"]["task_id"].clone()
    } else {
        client
            .ok(
                "tasks.create",
                json!({"company_id":company,"title":"Review","assignee_agent_id":agent}),
            )
            .await["task"]["id"]
            .clone()
    };
    let run = next_run(&mut specs.unwrap()).await;
    assert!(run.prompt.contains("present_ui"));
    (server, client, company, agent, task, run.mcp.unwrap().token)
}

#[tokio::test]
async fn charts_are_read_only_in_work_and_conversations() {
    let chart = json!({"kind":"chart","title":"Change","shape":"stacked_bar",
        "labels":["Mon","Tue","Wed"],"series":[{"name":"Sales","values":[1.5,null,-2]}],
        "unit":"money","currency":"USD","x_axis":"Day","y_axis":"Amount","footnote":"After tax"});
    for chat in [true, false] {
        let (server, mut client, c, _, t, token) = setup(chat).await;
        assert!(emit(&server, &token, chart.clone(), true).await.is_err());
        emit(&server, &token, chart.clone(), false).await.unwrap();
        let card = event(&mut client, "ui_block.created").await;
        assert_eq!(
            card[if chat {
                "assistant_thread_id"
            } else {
                "task_id"
            }],
            t
        );
        assert_eq!(card["kind"], "chart");
        assert_eq!(card["payload"], chart);
        assert_eq!(
            client.ok("ui_blocks.list", json!({"company_id":c})).await[0],
            card
        );
        assert_eq!(
            client.ok("inbox.list", json!({"company_id":c})).await["items"],
            json!([])
        );
        client
            .fails(
                "ui_blocks.resolve",
                json!({"company_id":c,"block_id":card["id"],"action":"submit","answers":{}}),
            )
            .await;
    }
}

#[tokio::test]
async fn chart_limits_are_checked_before_storage() {
    let (server, _, _, _, _, token) = setup(false).await;
    let series = json!({"name":"Orders","values":vec![1;8]});
    let ring = json!({"kind":"chart","title":"Orders","shape":"ring","labels":vec!["A";8],"series":[series],"unit":"number"});
    for patch in [
        json!({"series":[series,series]}),
        json!({"series":[]}),
        json!({"series":[{"name":"Orders","values":vec![-1;8]}]}),
        json!({"series":[{"name":"Orders","values":vec!["NaN";8]}]}),
        json!({"series":[{"name":"Orders","values":[1]}]}),
        json!({"labels":vec!["A";9],"series":[{"name":"Orders","values":vec![1;9]}]}),
        json!({"shape":"bar","series":vec![series.clone();7]}),
        json!({"shape":"area","labels":vec!["A";201],"series":[{"name":"Orders","values":vec![1;201]}]}),
        json!({"shape":"line","labels":vec!["語".repeat(80);200],"series":[{"name":"Orders","values":vec![1;200]}]}),
        json!({"currency":"USD"}),
        json!({"unit":"money"}),
        json!({"unit":"money","currency":"usd"}),
        json!({"y_axis":"y".repeat(81)}),
        json!({"title":" "}),
        json!({"shape":"pie"}),
        json!({"extra":true}),
    ] {
        let mut bad = ring.clone();
        bad.as_object_mut()
            .unwrap()
            .extend(patch.as_object().unwrap().clone());
        assert!(emit(&server, &token, bad, false).await.is_err(), "{patch}");
    }
    emit(&server, &token, ring, false).await.unwrap();
    emit(&server,&token,json!({"kind":"chart","shape":"line","title":"Change","unit":"percent","labels":vec!["A";200],"series":vec![json!({"name":"Orders","values":vec![1;200]});6]}),false).await.unwrap();
}

fn decision() -> Value {
    json!({"kind":"decision_card","title":"Which plan?","fields":[
        {"input":"single_choice","key":"plan","label":"Plan","required":true,
         "options":[{"label":"Basic","value":"b"}]},
        {"input":"text","key":"note","label":"Note","max_len":4}
    ]})
}

#[tokio::test]
async fn page_source_is_read_apart_and_can_never_answer() {
    let (server, mut client, c, _, t, token) = setup(false).await;
    let page =
        |html: &str| json!({"kind":"page","title":"Calendar","about":"Three days","html":html});
    let text = "<p>private page source</p><script src='https://example.invalid/file'></script>";
    for bad in [
        page(" "),
        page(&"é".repeat(zerohead_core::PAGE_BYTES / 2 + 1)),
        json!({"kind":"page","title":"A","about":"B","path":"../outside"}),
        json!({"kind":"page","title":"A","about":"B","html":text,"pictures":[]}),
        json!({"kind":"page","title":"A","about":"B","html":text,"path":"test"}),
    ] {
        assert!(emit(&server, &token, bad, false).await.is_err());
    }
    assert!(emit(&server, &token, page(text), true).await.is_err());
    let (_, response) = post(&server.url("/mcp"),Some(&token),json!({
        "jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"present_ui","arguments":{"block":page(text)}}
    })).await;
    assert_eq!(response["result"]["isError"], false, "{response}");
    let report = response["result"]["content"][0]["text"].as_str().unwrap();
    let card = event(&mut client, "ui_block.created").await;
    assert_eq!(card["task_id"], t);
    assert!(!card.to_string().contains("private page source"));
    assert_eq!(
        client
            .ok("ui_blocks.list", json!({"company_id":c,"task_id":t}))
            .await,
        json!([card])
    );
    let mut read = json!({"company_id":c,"block_id":card["id"],"offset":0});
    let response = client.ok("ui_blocks.read_page", read.clone()).await;
    assert_eq!(response["total_bytes"], text.len());
    assert_eq!(response["mime_type"], "application/octet-stream");
    assert!(card["payload"].get("pictures").is_none());
    assert!(report.contains("offline") && !report.contains("example.invalid"));
    read["width"] = json!(360);
    client.fails("ui_blocks.read_page", read).await;
    for action in ["dismiss", "apply", "submit"] {
        client
            .fails(
                "ui_blocks.resolve",
                json!({"company_id":c,"block_id":card["id"],"action":action}),
            )
            .await;
    }
    assert!(
        client.ok("inbox.list", json!({"company_id":c})).await["items"]
            .as_array()
            .unwrap()
            .is_empty()
    );
}

fn checklist() -> Value {
    json!({"kind":"checklist_card","title":"Steps","interactive":true,
           "items":[{"label":"Read","checked":false}]})
}

fn full_checklist() -> Value {
    // Stay within character limits while filling the UTF-8 byte budget exactly.
    let item = json!({"label":"🟢".repeat(80),"checked":true,"note":"🟢".repeat(600)});
    let mut card = json!({"kind":"checklist_card","title":"Steps","interactive":true,
                          "items":vec![item;12]});
    card["items"][11]["note"] = json!("");
    let remaining = UI_BLOCK_BYTES - card.to_string().len();
    card["items"][11]["note"] = json!("🟢".repeat(remaining / 4) + &"x".repeat(remaining % 4));
    assert_eq!(card.to_string().len(), UI_BLOCK_BYTES);
    card
}

async fn event(client: &mut Client, name: &str) -> Value {
    tokio::time::timeout(std::time::Duration::from_secs(10), client.event_named(name))
        .await
        .unwrap()["data"]["block"]
        .clone()
}

#[tokio::test]
async fn waiting_decision_blocks_once_replies_once_and_enforces_run_limit() {
    let (server, mut client, c, _, t, token) = setup(false).await;
    let filter = json!({"company_id":c,"task_id":t});
    assert!(emit(&server, &token, checklist(), true).await.is_err());
    emit(&server, &token, decision(), true).await.unwrap();
    let card = event(&mut client, "ui_block.created").await;
    assert_eq!(card["task_id"], t);
    assert!(card["run_id"].is_string());
    assert!(emit(&server, &token, decision(), true).await.is_err());
    let items = client.ok("inbox.list", json!({"company_id":c})).await;
    assert_eq!(items["items"].as_array().unwrap().len(), 1);
    assert_eq!(items["items"][0]["id"], card["inbox_item_id"]);
    assert_eq!(
        client.ok("tasks.get", filter.clone()).await["task"]["status"],
        "blocked"
    );
    let submit = |answers: Value| json!({"company_id":c,"block_id":card["id"],"action":"submit","answers":answers});
    for bad in [
        json!({}),
        json!({"plan":"x"}),
        json!({"plan":"b","note":"12345"}),
        json!({"plan":"b","other":true}),
    ] {
        client.fails("ui_blocks.resolve", submit(bad)).await;
    }
    let args = submit(json!({"plan":"b","note":"a\u{202e}b"}));
    let result = client.ok("ui_blocks.resolve", args.clone()).await;
    assert_eq!(
        event(&mut client, "ui_block.updated").await["status"],
        "resolved"
    );
    assert_eq!(client.ok("ui_blocks.resolve", args).await, result);
    assert_eq!(
        client.ok("tasks.get", filter.clone()).await["task"]["status"],
        "todo"
    );
    let replies = client.ok("tasks.comments", filter.clone()).await;
    assert_eq!(replies["comments"].as_array().unwrap().len(), 1);
    assert!(
        replies["comments"][0]["body"]
            .as_str()
            .unwrap()
            .contains("Plan: Basic\n- Note: ab")
    );
    let inbox = client.ok("inbox.list", json!({"company_id":c})).await;
    assert_eq!(inbox["needs_count"], 0);
    assert!(inbox["items"][0]["done_at"].is_i64());
    for _ in 0..3 {
        emit(&server, &token, checklist(), false).await.unwrap();
    }
    assert!(emit(&server, &token, checklist(), false).await.is_err());
    let blocks = client.ok("ui_blocks.list", filter.clone()).await;
    assert_eq!(blocks.as_array().unwrap().len(), 4);
    assert_eq!(blocks[0], result["block"]);
    let toggled = client
        .ok(
            "ui_blocks.toggle_check",
            json!({"company_id":c,"block_id":blocks[1]["id"],"item_index":0,"checked":true}),
        )
        .await;
    assert_eq!(toggled["payload"]["items"][0]["checked"], true);
    assert_eq!(client.ok("ui_blocks.list", filter).await[1], toggled);
    server.stop().await;
}

#[tokio::test]
async fn assistant_card_is_thread_scoped_and_cannot_block() {
    let (server, mut client, c, agent, t, token) = setup(true).await;
    assert!(emit(&server, &token, decision(), true).await.is_err());
    emit(&server, &token, decision(), false).await.unwrap();
    let cards = client
        .ok(
            "ui_blocks.list",
            json!({"company_id":c,"assistant_thread_id":t}),
        )
        .await;
    assert_eq!(cards[0]["agent_id"], agent);
    assert_eq!(cards[0]["assistant_thread_id"], t);
    assert!(cards[0]["run_id"].is_string());
    // A company assistant may still refer to its own chat thread.
    emit(
        &server,
        &token,
        json!({"kind":"entity_snapshot","refs":[{"kind":"task","id":t}]}),
        false,
    )
    .await
    .unwrap();
    client.ok("ui_blocks.resolve",json!({"company_id":c,"block_id":cards[0]["id"],"action":"submit","answers":{"plan":"b"}})).await;
    let comments = client
        .ok("tasks.comments", json!({"company_id":c,"task_id":t}))
        .await;
    assert!(
        comments["comments"]
            .as_array()
            .unwrap()
            .iter()
            .any(|r| r["body"].as_str().unwrap().contains("Basic"))
    );
    server.stop().await;
}

#[tokio::test]
async fn personal_tasks_are_indistinguishable_from_missing_references() {
    let (server, mut client, c, _, _, token) = setup(false).await;
    let personal = client
        .ok(
            "tasks.create",
            json!({
                "company_id":c,"title":"Owner reminder","kind":"personal"
            }),
        )
        .await["task"]
        .clone();
    assert_eq!(personal["kind"], "personal");
    let snapshot = |id: &Value| json!({"kind":"entity_snapshot","refs":[{"kind":"task","id":id}]});
    let update = |id: &Value| {
        json!({"kind":"action_proposal","title":"Finish task",
        "operations":[{"op":"update_task","task_id":id,"status":"done"}]})
    };
    let missing = json!(zerohead_core::TaskId::new());
    for block in [snapshot, update] {
        let error = emit(&server, &token, block(&personal["id"]), false)
            .await
            .unwrap_err();
        assert!(error.contains("Unknown company reference."), "{error}");
        assert_eq!(
            error,
            emit(&server, &token, block(&missing), false)
                .await
                .unwrap_err()
        );
    }
    assert_eq!(
        client.ok("ui_blocks.list", json!({"company_id":c})).await,
        json!([])
    );

    let work = client
        .ok("tasks.create", json!({"company_id":c,"title":"Draft"}))
        .await["task"]["id"]
        .clone();
    emit(&server, &token, update(&work), false).await.unwrap();
    let card = event(&mut client, "ui_block.created").await;
    client
        .ok(
            "tasks.update",
            json!({"company_id":c,"task_id":work,"kind":"personal"}),
        )
        .await;
    let mut apply = json!({"company_id":c,"block_id":card["id"],"action":"apply"});
    let drift = client.ok("ui_blocks.resolve", apply.clone()).await;
    assert_eq!(drift["drift"]["entries"][0]["missing"], true);
    apply["force_on_drift"] = json!(true);
    let error = client.call("ui_blocks.resolve", apply).await.unwrap_err();
    assert_eq!(error.message, "Referenced entity no longer exists.");
    let task = client
        .ok("tasks.get", json!({"company_id":c,"task_id":work}))
        .await;
    assert_eq!(task["task"]["kind"], "personal");
    assert_eq!(task["task"]["status"], "todo");
    server.stop().await;
}

#[tokio::test]
async fn hire_proposals_require_the_proposing_manager_before_persistence() {
    let (server, mut client, c, agent, _, token) = setup(false).await;
    let other = client
        .ok(
            "agents.create",
            json!({
                "company_id":c,"name":"Other","title":"Manager","adapter":"claude_code"
            }),
        )
        .await["agent"]["id"]
        .clone();
    let hire = |manager: Value| {
        json!({"kind":"action_proposal","title":"Hire writer",
        "operations":[{"op":"create_agent","name":"Writer","role":"Writer",
            "instructions":"Write reviews","adapter":"claude_code","manager_agent_id":manager}]})
    };
    let error = emit(&server, &token, hire(other), false).await.unwrap_err();
    assert!(
        error.contains("Only the proposing agent can request this hire."),
        "{error}"
    );
    emit(&server, &token, hire(agent), false).await.unwrap();
    let blocks = client.ok("ui_blocks.list", json!({"company_id":c})).await;
    assert_eq!(blocks.as_array().unwrap().len(), 1);
    server.stop().await;
}

#[tokio::test]
async fn unchecking_a_full_card_returns_a_validation_error_and_preserves_the_card() {
    let (server, mut client, c, _, _, token) = setup(false).await;
    emit(&server, &token, full_checklist(), false)
        .await
        .unwrap();
    let card = event(&mut client, "ui_block.created").await;
    let mut toggle = json!({"company_id":c,"block_id":card["id"],"item_index":0,"checked":false});
    let error = client
        .call("ui_blocks.toggle_check", toggle.clone())
        .await
        .unwrap_err();
    assert_eq!(error.message, "Card exceeds 32 KiB.");
    assert_eq!(
        client.ok("ui_blocks.list", json!({"company_id":c})).await[0],
        card
    );
    toggle["checked"] = json!(true);
    assert_eq!(client.ok("ui_blocks.toggle_check", toggle).await, card);
    server.stop().await;
}

#[tokio::test]
async fn proposals_check_company_drift_and_claim_before_concurrent_apply() {
    let (server, mut client, c, a, _, token) = setup(false).await;
    client
        .ok(
            "instance.update_settings",
            json!({"time_zone":"Asia/Tokyo"}),
        )
        .await;
    let other =
        client.ok("companies.create", json!({"name":"Other"})).await["company"]["id"].clone();
    let foreign = client
        .ok("teams.create", json!({"company_id":other,"name":"Private"}))
        .await["team"]["id"]
        .clone();
    let proposal = |ops: Value| json!({"kind":"action_proposal","title":"Prepare review","operations":ops,"impact_notes":["No changes"]});
    assert!(
        emit(
            &server,
            &token,
            json!({"kind":"entity_snapshot","refs":[{"kind":"team","id":foreign}]}),
            false
        )
        .await
        .is_err()
    );
    for bad in [
        json!({"op":"create_team","name":"Child","parent_team_id":foreign}),
        json!({"op":"create_task","title":"/mode auto"}),
        json!({"op":"create_routine","name":"Too often","prompt":"Check","schedule":{"kind":"daily","at":"08:00","also":["08:30"]},"assignee_agent_id":a}),
        json!({"op":"update_company_policy","field":"agents_hire_without_approval","enabled":true}),
        json!({"op":"update_agent","agent_id":a,"patch":{"adapter_config":{"command":"no"}}}),
    ] {
        assert!(
            emit(&server, &token, proposal(json!([bad])), false)
                .await
                .is_err()
        );
    }
    let ops = json!([
    {"op":"create_team","name":"Review"},
    {"op":"create_task","title":"Prepare report"},
    {"op":"create_routine","name":"Daily","prompt":"Prepare briefing","schedule":{"kind":"daily","at":"08:00","also":["10:00","13:15"]},"assignee_agent_id":a},
    {"op":"set_budget","scope":"company","monthly_limit_cents":3000},
    {"op":"update_agent","agent_id":a,"patch":{"role":"Lead"}},
    {"op":"create_agent","name":"Writer","role":"Writer","instructions":"Write reviews","adapter":"claude_code"},
    {"op":"create_team","name":"Skip"},
    {"op":"create_agent","name":"Restricted","role":"Writer","instructions":"Write reviews","adapter":"claude_code","paused":true}
    ]);
    emit(&server, &token, proposal(ops), false).await.unwrap();
    let card = event(&mut client, "ui_block.created").await;
    assert_eq!(card["payload"]["operations"][2]["time_zone"], "Asia/Tokyo");
    client
        .ok(
            "instance.update_settings",
            json!({"time_zone":"Europe/Paris"}),
        )
        .await;
    assert!(
        card["payload"]["impact_notes"][3]
            .as_str()
            .unwrap()
            .contains("$30.00")
    );
    assert_eq!(card["state_hash"].as_str().unwrap().len(), 64);
    let mut apply = json!({"company_id":c,"block_id":card["id"],"action":"apply"});
    for invalid in [json!([]), json!([8]), json!([1, 1])] {
        apply["selected_op_indices"] = invalid;
        client.fails("ui_blocks.resolve", apply.clone()).await;
    }
    apply["selected_op_indices"] = json!([0, 1, 2, 3, 4, 5, 7]);
    client
        .ok(
            "agents.update",
            json!({"company_id":c,"agent_id":a,"name":"Changed"}),
        )
        .await;
    let drift = client.ok("ui_blocks.resolve", apply.clone()).await;
    assert_eq!(drift["drifted"], true);
    assert_eq!(drift["block"]["status"], "active");
    assert_eq!(
        drift["drift"]["entries"][0]["entity"],
        format!("agent:{}", a.as_str().unwrap())
    );
    let company = json!({"company_id":c});
    assert_eq!(
        client.ok("teams.list", company.clone()).await["teams"],
        json!([])
    );
    apply["force_on_drift"] = json!(true);
    let mut second = server.client().await;
    let (x, y) = tokio::join!(
        client.call("ui_blocks.resolve", apply.clone()),
        second.call("ui_blocks.resolve", apply.clone())
    );
    let receipt = x.or(y).unwrap();
    assert_eq!(client.ok("ui_blocks.resolve", apply).await, receipt);
    let steps = &receipt["block"]["resolution"]["result"]["steps"];
    for i in 0..6 {
        assert_eq!(steps[i]["status"], "succeeded", "{steps}");
    }
    assert!(steps[5]["approval_id"].is_string(), "{steps}");
    assert!(steps[2]["approval_id"].is_string(), "{steps}");
    let review = client
        .ok(
            "approvals.get",
            json!({"company_id":c,"approval_id":steps[2]["approval_id"]}),
        )
        .await;
    assert_eq!(
        review["approval"]["routine_times"],
        "Every day at 08:00, 10:00, 13:15"
    );
    assert!(
        review["approval"]["details"]
            .as_str()
            .unwrap()
            .contains("08:00, 10:00, 13:15")
    );
    // The role edit in the same proposal leaves what this request shows as it was.
    let result = client
        .ok(
            "approvals.decide",
            json!({"company_id":c,"approval_id":steps[2]["approval_id"],"decision":"approved"}),
        )
        .await;
    assert_eq!(result["approval"]["status"], "approved");
    assert_eq!(
        client.ok("routines.list", company.clone()).await["routines"][0]["schedule"]["also"],
        json!(["10:00", "13:15"])
    );
    assert!(
        result["approval"]["details"]
            .as_str()
            .unwrap()
            .contains("08:00, 10:00, 13:15 (Asia/Tokyo)")
    );
    assert_eq!(steps[6]["status"], "skipped");
    assert_eq!(steps[7]["status"], "failed");
    for (method, field, n) in [
        ("teams.list", "teams", 1),
        ("agents.list", "agents", 1),
        ("tasks.list", "tasks", 2),
        ("routines.list", "routines", 1),
    ] {
        let list = client.ok(method, company.clone()).await;
        assert_eq!(list[field].as_array().unwrap().len(), n, "{list}");
    }
    let log = client.ok("activity.list", company).await;
    assert_eq!(
        log["activity"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|r| r["action"] == "ui_block.applied")
            .count(),
        6
    );
    server.stop().await;
}

#[tokio::test]
async fn dismiss_waiting_card_answers_inbox_and_normal_answers_expire_it() {
    let (server, mut client, c, _, t, token) = setup(false).await;
    emit(&server, &token, decision(), true).await.unwrap();
    let card = event(&mut client, "ui_block.created").await;
    let args = json!({"company_id":c,"block_id":card["id"],"action":"dismiss"});
    let b = client.ok("ui_blocks.resolve", args.clone()).await;
    assert_eq!(b["block"]["status"], "dismissed");
    assert_eq!(client.ok("ui_blocks.resolve", args).await, b);
    let query = json!({"company_id":c,"task_id":t});
    assert_eq!(
        client.ok("tasks.get", query.clone()).await["task"]["status"],
        "todo"
    );
    assert_eq!(
        client.ok("tasks.comments", query.clone()).await["comments"]
            .as_array()
            .unwrap()
            .len(),
        1
    );
    emit(&server, &token, decision(), true).await.unwrap();
    let next = event(&mut client, "ui_block.created").await;
    client
        .ok(
            "inbox.answer",
            json!({"company_id":c,"item_id":next["inbox_item_id"],"body":"Use basic"}),
        )
        .await;
    assert_eq!(
        client.ok("ui_blocks.list", query).await[1]["status"],
        "expired"
    );
    server.stop().await;
}

#[tokio::test]
async fn apply_all_preserves_existing_connector_and_budget_rules() {
    let (server, mut client, c, a, _, token) = setup(false).await;
    let company = json!({"company_id":c});
    let task = client
        .ok("tasks.create", json!({"company_id":c,"title":"Draft"}))
        .await["task"]["id"]
        .clone();
    let connector=client.ok("connectors.create",json!({
        "company_id":c,"slug":"test","name":"Test","url":"https://example.com/mcp","auth":{"type":"none"}
    })).await["connector"].clone();
    client
        .ok(
            "connectors.update",
            json!({
                "company_id":c,"connector_id":connector["id"],"disabled_tools":["existing"]
            }),
        )
        .await;
    client
        .ok(
            "budgets.set",
            json!({
                "company_id":c,"scope":"agent","agent_id":a,"limit_e7":10000000,
                "warn_percent":55,"reservation_e7":12345,"hard_stop":true
            }),
        )
        .await;
    let routine = client
        .ok(
            "routines.create",
            json!({
                "company_id":c,"title":"Review","agent_id":a,"time_zone":"UTC",
                "schedule":{"kind":"daily","at":"09:00"}
            }),
        )
        .await["routine"]["id"]
        .clone();
    let proposal = json!({"kind":"action_proposal","title":"Monthly settings","operations":[
        {"op":"update_task","task_id":task,"status":"done"},
        {"op":"toggle_routine","routine_id":routine,"paused":true},
        {"op":"toggle_connector_tool","connector_id":connector["id"],"tool_name":"write","disabled":true},
        {"op":"set_budget","scope":"agent","target_id":a,"monthly_limit_cents":2500},
        {"op":"update_company_policy","field":"granular_connector_access","enabled":true}
    ]});
    emit(&server, &token, proposal, false).await.unwrap();
    let card = event(&mut client, "ui_block.created").await;
    let result = client
        .ok(
            "ui_blocks.resolve",
            json!({"company_id":c,"block_id":card["id"],"action":"apply"}),
        )
        .await;
    let steps = &result["block"]["resolution"]["result"]["steps"];
    assert!(
        steps
            .as_array()
            .unwrap()
            .iter()
            .all(|s| s["status"] == "succeeded"),
        "{steps}"
    );
    let updated = client.ok("connectors.list", company.clone()).await["connectors"][0].clone();
    assert_eq!(updated["disabled_tools"], json!(["existing", "write"]));
    assert_eq!(updated["approval"], connector["approval"]);
    let budget = client.ok("budgets.list", company.clone()).await["budgets"][0].clone();
    assert_eq!(budget["limit_e7"], 250_000_000);
    assert_eq!(budget["warn_percent"], 55);
    assert_eq!(budget["reservation_e7"], 12345);
    assert_eq!(budget["hard_stop"], true);
    assert_eq!(
        client.ok("companies.settings", company).await["settings"]["granular_connector_access"],
        true
    );
    server.stop().await;
}

#[tokio::test]
async fn saved_views_are_scoped_bounded_and_transient() {
    const {
        assert!(
            API_LEVEL >= zerohead_core::LENSES_API_LEVEL && zerohead_core::LENSES_API_LEVEL == 66
        );
    }
    let server = TestServer::start().await;
    let mut client = server.client().await;
    let c = client.ok("companies.create", json!({"name":"Views"})).await["company"]["id"].clone();
    let other = client
        .ok("companies.create", json!({"name":"Elsewhere"}))
        .await["company"]["id"]
        .clone();
    let company = json!({"company_id":c});
    let team = client
        .ok("teams.create", json!({"company_id":c,"name":"Design"}))
        .await["team"]["id"]
        .clone();
    let task = client
        .ok("tasks.create", json!({"company_id":c,"title":"Visible"}))
        .await["task"]["id"]
        .clone();
    client
        .ok(
            "tasks.create",
            json!({"company_id":c,"title":"Private","kind":"personal"}),
        )
        .await;
    let tasks = json!({"kind":"filtered_tasks","status":[],"team_id":null,"limit":8});
    let budgets = json!({"kind":"team_budget_summary","team_ids":[team]});
    let spend = json!({"kind":"spend_comparison","days":7});
    for section in [
        budgets.clone(),
        json!({"kind":"filtered_tasks","status":[],"team_id":team,"limit":1}),
    ] {
        client
            .fails(
                "lenses.create",
                json!({"company_id":other,"title":"Wrong company","sections":[section]}),
            )
            .await;
    }
    for bad in [
        json!([]),
        json!(vec![tasks.clone(); 5]),
        json!([{"kind":"spend_comparison","days":0}]),
        json!([{"kind":"agent_roster","filter":"all","sql":""}]),
        json!([{"kind":"filtered_tasks","status":[],"limit":9}]),
    ] {
        client
            .fails(
                "lenses.create",
                json!({"company_id":c,"title":"Bad","sections":bad}),
            )
            .await;
    }
    for title in ["  ", "x\n", "x\u{202e}", &"界".repeat(141)] {
        client
            .fails(
                "lenses.create",
                json!({"company_id":c,"title":title,"sections":[tasks]}),
            )
            .await;
    }
    let saved=client.ok("lenses.create",json!({"company_id":c,"title":"朝","sections":[tasks,budgets,{"kind":"agent_roster","filter":"held"},{"kind":"routine_schedule","include_paused":true}]})).await;
    let key = json!({"company_id":c,"lens_id":saved["id"]});
    client
        .fails(
            "lenses.evaluate",
            json!({"company_id":other,"lens_id":saved["id"]}),
        )
        .await;
    let activity = client.ok("activity.list", company.clone()).await;
    let results = client.ok("lenses.evaluate", key.clone()).await;
    assert_eq!(results.as_array().unwrap().len(), 4);
    assert_eq!(results[0]["refs"], json!([{"kind":"task","id":task}]));
    assert_eq!(results[1]["rows"][0][0], "Design");
    for i in [2, 3] {
        assert_eq!(results[i]["rows"], json!([]));
    }
    assert_eq!(client.ok("activity.list", company.clone()).await, activity);
    assert_eq!(
        client.ok("ui_blocks.list", company.clone()).await,
        json!([])
    );
    assert_eq!(
        client.ok("runs.list", company.clone()).await["runs"],
        json!([])
    );
    client
        .ok("teams.delete", json!({"company_id":c,"team_id":team}))
        .await;
    assert_eq!(
        client.ok("lenses.evaluate", key.clone()).await[1]["rows"],
        json!([])
    );
    let mut update =
        json!({"company_id":c,"lens_id":saved["id"],"title":"Costs","sections":[budgets]});
    client.fails("lenses.update", update.clone()).await;
    let agent = client.ok("agents.create",json!({"company_id":c,"name":"Reader","title":"Reviewer","adapter":"claude_code","paused":true})).await["agent"]["id"].clone();
    client
        .ok(
            "routines.create",
            json!({
                "company_id":c,"title":"Morning","agent_id":agent,"instructions":"Check work",
                "schedule":{"kind":"daily","at":"09:00","also":["11:00","16:30"]},"time_zone":"UTC","paused":true
            }),
        )
        .await;
    update["sections"] = json!([spend,{"kind":"agent_roster","filter":"paused"},
        {"kind":"routine_schedule","include_paused":true},{"kind":"routine_schedule","include_paused":false}]);
    client.ok("lenses.update", update).await;
    let rows = client.ok("lenses.evaluate", key.clone()).await;
    assert_eq!(rows[0]["rows"][0][3], "No reports");
    assert_eq!(rows[1]["refs"], json!([{"kind":"agent","id":agent}]));
    assert_eq!(
        rows[2]["rows"][0],
        json!([
            "Morning",
            "Every day at 09:00, 11:00, 16:30",
            "UTC",
            "Paused"
        ])
    );
    assert_eq!(rows[3]["rows"], json!([]));
    client.ok("lenses.delete", key.clone()).await;
    client.fails("lenses.evaluate", key).await;
    assert_eq!(client.ok("lenses.list", company).await, json!([]));
}

#[tokio::test]
async fn save_lens_requires_review_tracks_teams_and_rechecks_capacity() {
    let (server, mut client, c, _, _, token) = setup(false).await;
    let team = client
        .ok("teams.create", json!({"company_id":c,"name":"Design"}))
        .await["team"]["id"]
        .clone();
    let sections = json!([{"kind":"team_budget_summary","team_ids":[team]}]);
    let proposal = json!({"kind":"action_proposal","title":"Pin view","operations":[{"op":"save_lens","title":"Watch","sections":sections}]});
    let company = json!({"company_id":c});
    for full in [false, true] {
        emit(&server, &token, proposal.clone(), false)
            .await
            .unwrap();
        let card = event(&mut client, "ui_block.created").await;
        assert!(
            card["payload"]["impact_notes"][0]
                .as_str()
                .unwrap()
                .contains("Watch")
        );
        let mut apply = json!({"company_id":c,"block_id":card["id"],"action":"apply"});
        if !full {
            assert_eq!(client.ok("lenses.list", company.clone()).await, json!([]));
            client
                .ok(
                    "teams.update",
                    json!({"company_id":c,"team_id":team,"name":"Renamed"}),
                )
                .await;
            assert_eq!(
                client.ok("ui_blocks.resolve", apply.clone()).await["drifted"],
                true
            );
        } else {
            let create = json!({"company_id":c,"title":"Another","sections":sections});
            for _ in 0..8 {
                client.ok("lenses.create", create.clone()).await;
            }
            let mut second = server.client().await;
            let (a, b) = tokio::join!(
                client.call("lenses.create", create.clone()),
                second.call("lenses.create", create)
            );
            assert_ne!(a.is_ok(), b.is_ok());
        }
        apply["force_on_drift"] = json!(true);
        let receipt = client.ok("ui_blocks.resolve", apply.clone()).await;
        assert_eq!(
            receipt["block"]["resolution"]["result"]["steps"][0]["status"],
            if full { "failed" } else { "succeeded" }
        );
        assert_eq!(client.ok("ui_blocks.resolve", apply).await, receipt);
        assert_eq!(
            client
                .ok("lenses.list", company.clone())
                .await
                .as_array()
                .unwrap()
                .len(),
            if full { 10 } else { 1 }
        );
    }
}

#[cfg(unix)]
#[tokio::test]
async fn review2_a_page_over_the_limit_of_cards_starts_no_browser() {
    use std::os::unix::fs::PermissionsExt;
    let (server, _client, _, _, _, token) = setup(false).await;
    let started = server.dir.path().join("started");
    let browser = server.dir.path().join("browser");
    let script = format!(
        "#!/bin/sh\ncase \"$*\" in *remote-debugging-port*) echo x >> '{}';; esac\n",
        started.display()
    );
    std::fs::write(&browser, script).unwrap();
    std::fs::set_permissions(&browser, std::fs::Permissions::from_mode(0o755)).unwrap();
    let store = server.server.store().clone();
    let mut config = store.get_browser_config().unwrap();
    config.binary_path = Some(browser.display().to_string());
    store.set_browser_config(&config).unwrap();
    let page = json!({"kind":"page","title":"Calendar","about":"Three days","html":"<p>Mon</p>"});
    emit(&server, &token, page.clone(), false).await.unwrap();
    assert!(!started.exists(), "posting a page started Chromium");
    for _ in 0..3 {
        emit(&server, &token, checklist(), false).await.unwrap();
    }
    let refused = emit(&server, &token, page, false).await.unwrap_err();
    assert!(refused.contains("four cards"), "{refused}");
    assert!(!started.exists(), "Chromium was started for a refused card");
}

// PAGE2-5: zerohead writes the words of a page before inserting its card.
// When it ends in between (an update, a restart), the words stay. No card names them, so they do
// not go away with the chat or the task, and they travel with every export.
#[tokio::test]
async fn review2_a_page_that_was_cut_off_is_gone_after_the_next_start() {
    let home = tempfile::tempdir().unwrap();
    let data = home.path().join("data");
    let at = data.clone();
    let server = TestServer::start_with(|config| config.home = at).await;
    let mut client = server.client().await;
    let company =
        client.ok("companies.create", json!({"name":"Cards"})).await["company"]["id"].clone();
    let company = zerohead_core::CompanyId::from(company.as_str().unwrap());
    let cut = server
        .server
        .store()
        .company_attachments_dir(&company)
        .join("pages")
        .join(zerohead_core::UiBlockId::new().as_str());
    std::fs::create_dir_all(&cut).unwrap();
    std::fs::write(cut.join("source"), "<p>private page source</p>").unwrap();
    client.close().await;
    server.stop().await;
    let server = TestServer::start_with(|config| config.home = data).await;
    assert!(!cut.exists(), "the words of a page without a card stayed");
    server.stop().await;
}

// PAGE2-10: Windows reads `/\` and `\/` at the beginning of a path as it reads `\\`: as another
// computer's folder. Looking for it signs in there with this person's name and password hash.
#[cfg(windows)]
#[tokio::test]
async fn review2_a_network_path_is_refused_before_anything_looks_for_it() {
    let (server, _client, _, _, _, token) = setup(false).await;
    for path in [
        r"\\127.0.0.1\sample\a.html",
        r"//127.0.0.1/sample/a.html",
        r"/\127.0.0.1\sample\a.html",
        r"\/127.0.0.1/sample/a.html",
    ] {
        let page = json!({"kind":"page","title":"A","about":"B","path":path});
        let refused = emit(&server, &token, page, false).await.unwrap_err();
        assert!(
            refused.contains("local file in the run folder"),
            "{path}: {refused}"
        );
    }
}

async fn ask_for(server: &TestServer, token: &str, app: &str) -> (bool, String) {
    let body = json!({
        "jsonrpc": "2.0", "id": 1, "method": "tools/call",
        "params": {"name": "connect_app", "arguments": {"app": app, "reason": "To read your new orders."}}
    });
    let (status, resp) = post(&server.url("/mcp"), Some(token), body).await;
    assert_eq!(status, 200, "{resp}");
    (
        resp["result"]["isError"] == false,
        resp["result"]["content"][0]["text"]
            .as_str()
            .unwrap()
            .to_owned(),
    )
}

/// `plan/72`: a bot asks, the owner signs in, and only his answer goes on.
#[tokio::test]
async fn a_bot_asks_for_an_app_and_only_a_connected_one_goes_on() {
    for chat in [true, false] {
        let (server, mut client, c, _, t, token) = setup(chat).await;
        let (made, words) = ask_for(&server, &token, "Telegram").await;
        assert!(!made, "{words}");
        // The card comes only from its own tool, which looks first.
        let forged = json!({"kind":"connect_app","app":"gmail","name":"Gmail","reason":"Now"});
        assert!(emit(&server, &token, forged, false).await.is_err());

        let (made, words) = ask_for(&server, &token, "google mail").await;
        assert!(!made, "{words}");
        let (made, words) = ask_for(&server, &token, "Gmail").await;
        assert!(made, "{words}");
        let card = event(&mut client, "ui_block.created").await;
        assert_eq!(card["kind"], "connect_app");
        assert_eq!(
            card["payload"],
            json!({"kind":"connect_app","app":"gmail","name":"Gmail","reason":"To read your new orders."})
        );
        let (made, words) = ask_for(&server, &token, "gmail").await;
        assert!(made && words.contains("already has a card"), "{words}");
        let cards = client.ok("ui_blocks.list", json!({"company_id":c})).await;
        assert_eq!(cards.as_array().unwrap().len(), 1);

        // A task waits for the answer. A chat does not stand in the Inbox.
        let inbox = client.ok("inbox.list", json!({"company_id":c})).await;
        assert_eq!(
            inbox["items"].as_array().unwrap().len(),
            usize::from(!chat),
            "{inbox}"
        );
        if !chat {
            assert_eq!(inbox["items"][0]["title"], "Connect Gmail");
            let task = client
                .ok("tasks.get", json!({"company_id":c,"task_id":t}))
                .await;
            assert_eq!(task["task"]["status"], "blocked");
        }

        let go_on = json!({"company_id":c,"block_id":card["id"],"action":"submit"});
        assert_eq!(
            client.fails("ui_blocks.resolve", go_on.clone()).await,
            "conflict"
        );
        server
            .server
            .store()
            .company(&zerohead_core::CompanyId::from(c.as_str().unwrap()))
            .unwrap()
            .create_composio_connector(zerohead_store::NewComposioConnector {
                id: zerohead_core::ConnectorId::new(),
                slug: "gmail".into(),
                name: "Gmail".into(),
                toolkit: "gmail".into(),
                version: "unversioned".into(),
                account_id: Some("ca_test".into()),
                account_status: zerohead_core::ComposioAccountStatus::Active,
                auth_config_id: None,
                user_id: Some(zerohead_connectors::CLI_USER_ID.into()),
                imported: false,
                approval: zerohead_core::ConnectorApproval::Always,
            })
            .unwrap();
        let done = client.ok("ui_blocks.resolve", go_on).await;
        assert_eq!(done["block"]["status"], "resolved");
        let said = client.event_named("comment.created").await;
        assert_eq!(
            said["data"]["comment"]["body"],
            "Gmail is connected. Please go on."
        );
        let (made, words) = ask_for(&server, &token, "Gmail").await;
        assert!(made && words.contains("connected already"), "{words}");
        server.stop().await;
    }
}
