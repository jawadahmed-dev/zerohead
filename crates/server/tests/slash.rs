mod common;
use common::{Client, TestServer, fake_agent};
use serde_json::{Value, json};
use std::{fs, time::Duration};
use zerohead_core::{AdapterKind, AgentId, CompanyId, ErrorCode, HarnessConnection};

async fn run(client: &mut Client, ctx: &Value, input: &str) -> Value {
    let mut p = ctx.clone();
    p["input"] = json!(input);
    client.ok("slash.execute", p).await["outcome"].clone()
}

async fn refused(client: &mut Client, ctx: &Value, input: &str) {
    let mut p = ctx.clone();
    p["input"] = json!(input);
    assert_eq!(
        client.call("slash.execute", p).await.unwrap_err().code,
        ErrorCode::Invalid,
        "{input}"
    );
}

async fn company(client: &mut Client, name: &str) -> Value {
    client.ok("companies.create", json!({"name":name})).await["company"]["id"].clone()
}

#[test]
fn slash_commands_are_available_from_api_level_58() {
    assert_eq!(zerohead_core::SLASH_COMMANDS_API_LEVEL, 58);
    const { assert!(zerohead_core::API_LEVEL >= zerohead_core::SLASH_COMMANDS_API_LEVEL) };
}

#[tokio::test]
async fn refresh_omits_empty_cli_versions() {
    let server = TestServer::start_unconnected().await;
    server
        .server
        .store()
        .set_harness_connection(&HarnessConnection {
            harness: AdapterKind::Codex,
            path: "codex".into(),
            version: String::new(),
            connected_at: 1,
            settings_file: None,
        })
        .unwrap();
    let mut client = server.client().await;
    let result = client
        .ok(
            "harness.commands",
            json!({"harness":"codex","refresh":true}),
        )
        .await;
    let catalog = &result["catalogs"][0];
    assert_eq!(catalog["harness"], "codex");
    assert!(catalog.get("cli_version").is_none());
    server.stop().await;
}

#[tokio::test]
async fn discovery_refreshes_only_changed_commands_and_merges_passive_observations() {
    let server = TestServer::start().await;
    let mut client = server.client().await;
    let root = server.dir.path().join("home/.claude/commands");
    fs::create_dir_all(&root).unwrap();
    fs::write(root.join("local.md"), "Check $ARGUMENTS").unwrap();
    let params = json!({"harness":"claude_code","refresh":true});
    let first = client.ok("harness.commands", params.clone()).await;
    assert!(!first.to_string().contains("Check $ARGUMENTS"));
    assert!(!first.to_string().contains(".claude"));
    assert_eq!(
        client.event_named("harness.commands_updated").await["data"]["harness"],
        "claude_code"
    );
    assert_eq!(first, client.ok("harness.commands", params.clone()).await);
    assert!(client.no_event_within(Duration::from_millis(100)).await);
    let id = company(&mut client, "Example").await;
    let agent = client.ok("agents.create",json!({"company_id":id,"name":"Tester","title":"Tester","adapter":"claude_code","adapter_config":fake_agent("claude_commands")})).await["agent"]["id"].clone();
    client
        .ok("agents.run_now", json!({"company_id":id,"agent_id":agent}))
        .await;
    client.event_named("harness.commands_updated").await;
    let ctx = json!({"surface":"tasks","company_id":id,"agent_id":agent});
    let cached = client.ok("harness.commands", params.clone()).await;
    let commands = cached["catalogs"][0]["commands"].as_array().unwrap();
    assert!(
        commands
            .iter()
            .any(|c| c["name"] == "remote-review" && c["source"] == "passive")
    );
    assert!(!cached.to_string().contains("login"));
    assert_eq!(commands.iter().filter(|c| c["name"] == "local").count(), 1);
    assert!(
        run(&mut client, &ctx, "/claude:local changes").await["expanded_prompt_preview"]
            .as_str()
            .unwrap()
            .contains("Check changes")
    );
    fs::remove_file(root.join("local.md")).unwrap();
    let changed = client.ok("harness.commands", params).await;
    assert!(
        changed["catalogs"][0]["commands"]
            .as_array()
            .unwrap()
            .iter()
            .any(|c| c["name"] == "local" && c["source"] == "passive")
    );
    server.stop().await;
}

#[tokio::test]
async fn qualified_commands_preserve_scope_and_recheck_membership_and_frontmatter() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let id = company(&mut client, "Example").await;
    let other = company(&mut client, "Other").await;
    let agent = client.ok("agents.create",json!({"company_id":id,"name":"Tester","title":"Tester","adapter":"codex","paused":true})).await["agent"]["id"].clone();
    let team = client
        .ok(
            "teams.create",
            json!({"company_id":id,"name":"Quality Engineering"}),
        )
        .await["team"]["id"]
        .clone();
    client
        .ok(
            "agents.update",
            json!({"company_id":id,"agent_id":agent,"team_id":team}),
        )
        .await;
    let ctx = json!({"surface":"tasks","company_id":id,"agent_id":agent});
    let path = format!("teams/{}/skills/review.md", team.as_str().unwrap());
    for (path, body) in [
        (path.as_str(), "team"),
        ("skills/review.md", "company"),
        ("skills/note.md", "note"),
        ("skills/model.md", "model"),
    ] {
        client
            .ok(
                "skills.save",
                json!({"company_id":id,"path":path,"frontmatter":{},"body":body}),
            )
            .await;
    }
    client.ok("personal_skills.save",json!({"path":"skills/review.md","frontmatter":{"surfaces":["tasks"]},"body":"personal $1 $ARGUMENTS"})).await;
    for (method, source) in [
        ("skills.sources.add", "company"),
        ("personal_skills.sources.add", "personal"),
    ] {
        let folder = server.dir.path().join(source);
        fs::create_dir_all(&folder).unwrap();
        fs::write(folder.join("review.md"), format!("linked {source}")).unwrap();
        client
            .ok(
                method,
                json!({"company_id":id,"name":"Shared","path":folder}),
            )
            .await;
    }
    let listed = client.ok("slash.catalog", ctx.clone()).await;
    let review: Vec<_> = listed["entries"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|e| e["name"] == "review")
        .collect();
    assert_eq!(
        review
            .iter()
            .map(|e| e["qualified_name"].as_str().unwrap())
            .collect::<Vec<_>>(),
        [
            "team:quality-engineering:review",
            "company:review",
            "personal:review",
            "ext:shared:review",
            "ext:shared:review:2",
            "codex:review"
        ]
    );
    assert_eq!(review[0]["requires_qualification"], false);
    assert!(
        review[1..]
            .iter()
            .all(|e| e["requires_qualification"] == true)
    );
    for (input, expected) in [
        ("/review", "team"),
        ("/company:review", "company"),
        ("/personal:review $2", "personal $2 $2"),
        ("/ext:shared:review", "linked company"),
        ("/ext:shared:review:2", "linked personal"),
        ("/codex:review", "Review the changes"),
    ] {
        let outcome = run(&mut client, &ctx, input).await;
        let text = outcome["expanded_prompt_preview"].as_str().unwrap();
        assert!(
            text.contains(expected)
                && text.contains("## Invoked skill")
                && text.contains("bypass approvals"),
            "{text}"
        );
    }
    assert_eq!(run(&mut client, &ctx, "/m").await["kind"], "control_notice");
    assert_eq!(
        run(&mut client, &ctx, "/company:model").await["invocation"]["kind"],
        "skill"
    );
    let bridge = json!({"surface":"bridge","company_id":id});
    assert_eq!(
        run(&mut client, &bridge, "/note buy milk").await["invocation"]["execution_mode"],
        "control_plane"
    );
    assert_eq!(
        run(&mut client, &bridge, "/company:note").await["invocation"]["skill_scope"],
        "company"
    );
    refused(&mut client, &bridge, "/personal:review").await;
    refused(&mut client, &bridge, "/codex:review").await;
    assert_eq!(
        client
            .fails(
                "slash.execute",
                json!({"surface":"chat","input":"/personal:review"})
            )
            .await,
        "conflict"
    );
    assert_eq!(
        run(
            &mut client,
            &json!({"surface":"home_dock"}),
            "/personal:review test"
        )
        .await["invocation"]["skill_scope"],
        "personal"
    );
    assert!(
        client
            .call(
                "slash.execute",
                json!({"surface":"tasks","company_id":other,"agent_id":agent,"input":"/review"})
            )
            .await
            .is_err()
    );
    client
        .ok(
            "agents.update",
            json!({"company_id":id,"agent_id":agent,"team_id":null}),
        )
        .await;
    refused(&mut client, &ctx, "/team:quality-engineering:review").await;
    client.ok("skills.save",json!({"company_id":id,"path":"skills/review.md","frontmatter":{"applies_to":{"teams":[team]}},"body":"restricted"})).await;
    refused(&mut client, &ctx, "/company:review").await;
    client.ok("personal_skills.save",json!({"path":"skills/review.md","frontmatter":{"user_invocable":false},"body":"disabled"})).await;
    refused(&mut client, &ctx, "/personal:review").await;
    refused(
        &mut client,
        &json!({"surface":"tasks","skill_path":"skills/review.md"}),
        "/review",
    )
    .await;
    server.stop().await;
}

#[tokio::test]
async fn model_change_accepts_legacy_agent_secrets_without_exposing_them() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let id = company(&mut client, "Example").await;
    let created = client
        .ok(
            "agents.create",
            json!({
                "company_id":id, "name":"Tester", "title":"Tester", "adapter":"claude_code",
                "paused":true, "adapter_config":{"model":"opus"}
            }),
        )
        .await;
    let agent = &created["agent"]["id"];
    let db = server
        .server
        .store()
        .company(&CompanyId::from(id.as_str().unwrap()))
        .unwrap();
    let mut stored = db
        .get_agent(&AgentId::from(agent.as_str().unwrap()))
        .unwrap();
    stored.adapter_config["secrets"] = json!(["legacy-test-value"]);
    db.save_agent(&stored).unwrap();

    let ctx = json!({"surface":"assistants","company_id":id,"agent_id":agent});
    let outcome = run(&mut client, &ctx, "/model sonnet").await;
    assert_eq!(outcome["kind"], "confirm_required");
    assert!(!outcome.to_string().contains("legacy-test-value"));
    let confirmed = client
        .ok("slash.execute", outcome["action_payload"].clone())
        .await;
    assert_eq!(confirmed["outcome"]["kind"], "control_notice");
    assert!(!confirmed.to_string().contains("legacy-test-value"));
    assert_eq!(
        db.get_agent(&stored.id).unwrap().adapter_config["model"],
        json!("sonnet")
    );
    let fetched = client
        .ok("agents.get", json!({"company_id":id,"agent_id":agent}))
        .await;
    assert_eq!(fetched["agent"]["adapter_config"]["model"], json!("sonnet"));
    assert!(!fetched.to_string().contains("legacy-test-value"));
    server.stop().await;
}

#[tokio::test]
async fn task_reads_overrides_and_requires_confirmation_before_dispatching_agent_changes() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let id = company(&mut client, "Example").await;
    let agent = client.ok("agents.create",json!({"company_id":id,"name":"Tester","title":"Tester","adapter":"claude_code","paused":true,"adapter_config":{"model":"opus"}})).await["agent"]["id"].clone();
    let task = client.ok("tasks.create",json!({"company_id":id,"title":"Test","assignee_agent_id":agent,"model_override":"sonnet","effort_override":"low"})).await["task"]["id"].clone();
    let ctx = json!({"surface":"tasks","company_id":id,"task_id":task});
    for (input, expected) in [("/model", "sonnet"), ("/effort", "low")] {
        assert!(
            run(&mut client, &ctx, input).await["notice"]
                .as_str()
                .unwrap()
                .contains(expected)
        );
    }
    for input in ["/m sonnet", "/thinking high", "/mode plan"] {
        let outcome = run(&mut client, &ctx, input).await;
        assert_eq!(outcome["kind"], "confirm_required");
        assert_eq!(outcome["action_payload"]["agent_id"], agent);
        let confirmed = client
            .ok("slash.execute", outcome["action_payload"].clone())
            .await;
        assert_eq!(confirmed["outcome"]["kind"], "control_notice");
    }
    for input in [
        "/model invalid-id",
        "/effort bad",
        "/mode bypassPermissions",
    ] {
        refused(&mut client, &ctx, input).await;
    }
    let stored = client
        .ok("agents.get", json!({"company_id":id,"agent_id":agent}))
        .await;
    assert_eq!(stored["agent"]["adapter_config"]["model"], json!("sonnet"));
    assert_eq!(stored["agent"]["adapter_config"]["effort"], json!("high"));
    assert_eq!(
        stored["agent"]["adapter_config"]["permission_mode"],
        json!("plan")
    );
    let stored_task = client
        .ok("tasks.get", json!({"company_id":id,"task_id":task}))
        .await;
    assert_eq!(stored_task["task"]["model_override"], json!("sonnet"));
    assert_eq!(stored_task["task"]["effort_override"], json!("low"));
    server.stop().await;
}

#[tokio::test]
async fn independent_agent_uses_own_memory_and_truncates_expansion_on_a_character_boundary() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let id = company(&mut client, "Example").await;
    let agent = client.ok("agents.create",json!({"company_id":id,"name":"Tester","title":"Tester","adapter":"codex","independent":true,"paused":true})).await["agent"]["id"].clone();
    let ctx = json!({"surface":"assistants","company_id":id,"agent_id":agent});
    client.ok("skills.save",json!({"company_id":id,"agent_id":agent,"path":"skills/check.md","frontmatter":{},"body":"$1 ".repeat(10000)})).await;
    client
        .ok(
            "skills.save",
            json!({"company_id":id,"path":"skills/check.md","frontmatter":{},"body":"company"}),
        )
        .await;
    client
        .ok(
            "personal_skills.save",
            json!({"path":"skills/check.md","frontmatter":{},"body":"personal"}),
        )
        .await;
    let out = run(&mut client, &ctx, "/check 🧭").await;
    assert_eq!(out["invocation"]["skill_scope"], "agent");
    let expanded = out["expanded_prompt_preview"].as_str().unwrap();
    assert!(
        expanded.contains("🧭") && expanded.contains("truncated") && expanded.len() < 17 * 1024
    );
    refused(&mut client, &ctx, "/company:check").await;
    assert_eq!(
        run(&mut client, &ctx, "/personal:check").await["invocation"]["skill_scope"],
        "personal"
    );
    server.stop().await;
}

async fn wait_for_run_started(db: &zerohead_store::CompanyDb, run_id: &zerohead_core::RunId) {
    let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
    loop {
        if let Ok(run) = db.get_run(run_id)
            && run.started_at.is_some()
        {
            return;
        }
        assert!(
            tokio::time::Instant::now() < deadline,
            "timed out waiting for run {run_id} mark_started"
        );
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
}

#[tokio::test]
async fn assistants_and_tasks_inject_invoked_skill_and_log_uses_and_controls() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let team_id = client
        .ok("teams.create", json!({"company_id":co_id,"name":"Core"}))
        .await["team"]["id"]
        .clone();
    let worker_id = client
        .ok(
            "agents.create",
            json!({
                "company_id":co_id,"name":"Worker","title":"Dev",
                "adapter":"antigravity","adapter_config":{}
            }),
        )
        .await["agent"]["id"]
        .clone();
    let assistant_id = client
        .ok(
            "agents.create",
            json!({
                "company_id":co_id,"name":"Helper","title":"Assistant",
                "adapter":"claude_code","independent":true,"adapter_config":{}
            }),
        )
        .await["agent"]["id"]
        .clone();

    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/review.md",
                "frontmatter":{"name":"Review","description":"Code review"},
                "body":"REVIEW_PLAYBOOK_BODY target=$ARGUMENTS"
            }),
        )
        .await;
    let team_skill_path = format!("teams/{}/skills/secret.md", team_id.as_str().unwrap());
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":team_skill_path,
                "frontmatter":{"name":"Secret"},
                "body":"TEAM_SECRET"
            }),
        )
        .await;
    client
        .ok(
            "personal_skills.save",
            json!({
                "path":"skills/my-personal.md",
                "frontmatter":{"name":"My personal"},
                "body":"PERSONAL_ONLY_BODY"
            }),
        )
        .await;

    // Unauthorized scope crossing on tasks.create is rejected.
    let err = client
        .call(
            "tasks.create",
            json!({
                "company_id":co_id,"title":"/team:core:secret check",
                "assignee_agent_id":worker_id
            }),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);

    // Control command on tasks.create is rejected.
    let err = client
        .call(
            "tasks.create",
            json!({
                "company_id":co_id,"title":"/model sonnet",
                "assignee_agent_id":worker_id
            }),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);

    // Plain task does NOT get personal skill in passive catalog.
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Plain task","assignee_agent_id":worker_id}),
        )
        .await;
    let plain_spec = common::next_run(&mut specs).await;
    assert!(!plain_spec.prompt.contains("PERSONAL_ONLY_BODY"));
    assert!(!plain_spec.prompt.contains("## Invoked skill"));
    // Cancel the held run using /stop!
    let stop_out = run(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id,"agent_id":worker_id}),
        "/stop",
    )
    .await;
    assert_eq!(stop_out["kind"], "control_notice");
    assert_eq!(stop_out["notice"], "Stopped 1 active run.");

    // Task created with /review injects ## Invoked skill, SKILLS_NOTICE, disable_slash_commands, and logs skill_uses.
    let task_res = client
        .ok(
            "tasks.create",
            json!({
                "company_id":co_id,"title":"/review auth.rs",
                "assignee_agent_id":worker_id
            }),
        )
        .await;
    assert_eq!(task_res["task"]["invoked_skill_path"], "skills/review.md");
    assert_eq!(task_res["task"]["invocation"]["command"], "/review");
    let review_spec = common::next_run(&mut specs).await;
    assert!(review_spec.prompt.contains("## Invoked skill: Review"));
    assert!(
        review_spec
            .prompt
            .contains("REVIEW_PLAYBOOK_BODY target=auth.rs")
    );
    assert!(review_spec.prompt.contains("bypass approvals"));
    assert_eq!(review_spec.config["disable_slash_commands"], json!(true));
    let db = server.server.store().company(&cid).unwrap();
    let review_run_id = zerohead_core::RunId::from(review_spec.run_id.clone());
    wait_for_run_started(&db, &review_run_id).await;
    let uses = db.list_skill_uses_for_run(&review_run_id).unwrap();
    assert!(uses.iter().any(|u| u.skill_path == "skills/review.md"));

    // /cost and /skills on tasks surface
    assert!(
        run(
            &mut client,
            &json!({"surface":"tasks","company_id":co_id,"task_id":task_res["task"]["id"]}),
            "/cost"
        )
        .await["notice"]
            .as_str()
            .unwrap()
            .contains("Tokens:")
    );
    assert!(
        run(
            &mut client,
            &json!({"surface":"tasks","company_id":co_id,"agent_id":worker_id}),
            "/skills"
        )
        .await["notice"]
            .as_str()
            .unwrap()
            .contains("/review")
    );

    // /new on assistants creates a new empty thread with no wakeup.
    let new_out = run(
        &mut client,
        &json!({"surface":"assistants","company_id":co_id,"agent_id":assistant_id}),
        "/new",
    )
    .await;
    assert_eq!(new_out["kind"], "control_notice");
    let thread_id = new_out["created_thread_id"].as_str().unwrap().to_owned();

    // tasks.comment with /personal:my-personal stores invocation and injects into prompt.
    let msg_res = client
        .ok(
            "tasks.comment",
            json!({
                "company_id":co_id,"task_id":thread_id,
                "body":"/personal:my-personal help"
            }),
        )
        .await;
    assert_eq!(msg_res["comment"]["invocation"]["skill_scope"], "personal");
    let asst_spec = common::next_run(&mut specs).await;
    assert!(asst_spec.prompt.contains("PERSONAL_ONLY_BODY"));
    assert!(asst_spec.prompt.contains("## Invoked skill: My personal"));
    wait_for_run_started(&db, &zerohead_core::RunId::from(asst_spec.run_id.clone())).await;
    let p_stats = server.server.store().personal_skill_stats_map().unwrap();
    assert!(
        p_stats
            .get("skills/my-personal.md")
            .is_some_and(|s| s.uses >= 1)
    );

    // A model is chosen for this chat alone, so nobody has to confirm it.
    client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":thread_id,"body":"/model sonnet"}),
        )
        .await;
    let bot = zerohead_core::AgentId::from(assistant_id.as_str().unwrap());
    assert_ne!(
        db.get_agent(&bot).unwrap().adapter_config["model"],
        "sonnet"
    );

    // On a task it would change the agent for everything, so a comment is refused and the app has
    // to ask first.
    let err = client
        .call(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":task_res["task"]["id"],"body":"/mode plan"}),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Conflict);

    // What would delete messages is never done by a command sent as a message.
    let err = client
        .call(
            "tasks.comment",
            json!({
                "company_id":co_id,"task_id":thread_id,
                "body":"/clear"
            }),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Conflict);

    server.stop().await;
}

#[tokio::test]
async fn creation_requests_block_control_commands_without_side_effects_and_stop_requires_target() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let agent_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();
    let assistant_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Helper","title":"Assistant","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();

    // Start an active run on Worker.
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Active work","assignee_agent_id":agent_id}),
        )
        .await;
    let spec = common::next_run(&mut specs).await;
    let db = server.server.store().company(&cid).unwrap();
    let run_id = zerohead_core::RunId::from(spec.run_id.clone());
    wait_for_run_started(&db, &run_id).await;

    // B1: unassigned `tasks.create` with `/stop` must fail WITHOUT cancelling active runs.
    let err = client
        .call("tasks.create", json!({"company_id":co_id,"title":"/stop"}))
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);
    tokio::time::sleep(Duration::from_millis(50)).await;
    assert_eq!(
        db.get_run(&run_id).unwrap().status,
        zerohead_core::RunStatus::Running,
        "unassigned tasks.create /stop must not cancel active runs"
    );

    // Direct `slash.execute` `/stop` with neither task_id nor agent_id must also fail.
    refused(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id}),
        "/stop",
    )
    .await;
    assert_eq!(
        db.get_run(&run_id).unwrap().status,
        zerohead_core::RunStatus::Running
    );

    // B1: `assistants.create_thread` with `/new` must fail WITHOUT creating any empty thread.
    let err = client
        .call(
            "assistants.create_thread",
            json!({"company_id":co_id,"agent_id":assistant_id,"message":"/new"}),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);
    let bots = client
        .ok(
            "bot_chats.list",
            json!({"company_id":co_id,"agent_ids":[assistant_id]}),
        )
        .await;
    assert_eq!(bots["bots"][0]["threads"], json!([]));

    server.stop().await;
}

#[tokio::test]
async fn skills_command_never_discloses_personal_skill_bodies_or_company_notices() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let worker_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let assistant_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Helper","title":"Assistant","adapter":"claude_code","independent":true,"paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let task_id = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Work","assignee_agent_id":worker_id}),
        )
        .await["task"]["id"]
        .clone();
    let thread_id = client.thread(&co_id, &assistant_id, "Hello").await["chat"]["task_id"].clone();
    // Descriptionless personal skill whose body holds a unique private marker.
    const PRIVATE_MARKER: &str = "PRIVATE_PERSONAL_BODY_SECRET_98765";
    client
        .ok(
            "personal_skills.save",
            json!({
                "path":"skills/diary.md",
                "frontmatter":{"name":"Diary"},
                "body": format!("{PRIVATE_MARKER} keep this private.")
            }),
        )
        .await;
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/public.md",
                "frontmatter":{"name":"Public","description":"Company runbook"},
                "body":"Public body"
            }),
        )
        .await;

    // 1. tasks.comment /skills omits personal skills completely.
    let task_comment = client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":task_id,"body":"/skills"}),
        )
        .await["comment"]["body"]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(task_comment.contains("/public"));
    assert!(!task_comment.contains("diary"));
    assert!(!task_comment.contains(PRIVATE_MARKER));

    // 2. tasks.comment /skills omits personal skills completely.
    let asst_comment = client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":thread_id,"body":"/skills"}),
        )
        .await["comment"]["body"]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(!asst_comment.contains("diary"));
    assert!(!asst_comment.contains(PRIVATE_MARKER));

    // 4. Subsequent agent wakeup prompt never sees the private marker.
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":worker_id,"status":"active"}),
        )
        .await;
    let spec = common::next_run(&mut specs).await;
    assert!(!spec.prompt.contains(PRIVATE_MARKER));

    server.stop().await;
}

#[tokio::test]
async fn wakeup_enforces_applies_to_for_all_scopes_and_exact_originating_surface() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let agent_a = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"AgentA","title":"A","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let agent_b = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"AgentB","title":"B","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();

    // (a) Restricted personal skill only applies to agent_a.
    client
        .ok(
            "personal_skills.save",
            json!({
                "path":"skills/a-only.md",
                "frontmatter":{"name":"A Only","applies_to":{"agents":[agent_a]}},
                "body":"SECRET_AGENT_A_ONLY"
            }),
        )
        .await;
    let task_a = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/personal:a-only run","assignee_agent_id":agent_a}),
        )
        .await["task"]["id"]
        .clone();
    // Reassign to unauthorized agent_b -> wakeup must NOT inject personal skill.
    client
        .ok(
            "tasks.update",
            json!({"company_id":co_id,"task_id":task_a,"assignee_agent_id":agent_b}),
        )
        .await;
    let spec_b = common::next_run(&mut specs).await;
    assert!(
        !spec_b.prompt.contains("SECRET_AGENT_A_ONLY"),
        "restricted personal skill must not inject after reassignment to unauthorized agent"
    );
    // Cancel active run on agent_b so next task can run.
    let _ = run(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id,"agent_id":agent_b}),
        "/stop",
    )
    .await;
    tokio::time::sleep(Duration::from_millis(50)).await;

    // (b) Bridge-originated task whose skill later drops `bridge` from `surfaces`.
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/triage.md",
                "frontmatter":{"name":"Triage","description":"Triage issues","when_to_use":"Use for triage","surfaces":["bridge","tasks"]},
                "body":"BRIDGE_TRIAGE_BODY"
            }),
        )
        .await;
    let bridge_inv = zerohead_core::SlashInvocation {
        kind: zerohead_core::SlashKind::Skill,
        execution_mode: zerohead_core::SlashExecutionMode::SkillExpansion,
        command: "/triage".into(),
        label: "Triage".into(),
        surface: Some(zerohead_core::SlashSurface::Bridge),
        args: Some("issue".into()),
        skill_path: Some("skills/triage.md".into()),
        skill_scope: Some(zerohead_core::SkillScope::Company),
        scope_agent_id: None,
        harness: None,
    };
    let db = server.server.store().company(&cid).unwrap();
    let bridge_task = db
        .create_task(zerohead_store::NewTask {
            title: "issue".into(),
            description: String::new(),
            status: zerohead_core::TaskStatus::Todo,
            kind: zerohead_core::TaskKind::Work,
            priority: zerohead_core::TaskPriority::Medium,
            project_id: None,
            inherit_default_project: false,
            assignee_agent_id: Some(AgentId::from(agent_a.as_str().unwrap())),
            assignee_team_id: None,
            parent_task_id: None,
            created_by: zerohead_core::Actor::User,
            blocked_by: vec![],
            workspace_mode: None,
            model_override: None,
            effort_override: None,
            model_override_set_by: None,
            invoked_skill_path: Some("skills/triage.md".into()),
            invocation: Some(bridge_inv),
        })
        .unwrap();
    // Now drop `bridge` from frontmatter `surfaces` (keeping only `tasks`).
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/triage.md",
                "frontmatter":{"name":"Triage","description":"Triage issues","when_to_use":"Use for triage","surfaces":["tasks"]},
                "body":"BRIDGE_TRIAGE_BODY"
            }),
        )
        .await;
    // Resume agent_a and wake it on the bridge task.
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":agent_a,"status":"active"}),
        )
        .await;
    db.add_wakeup(
        &AgentId::from(agent_a.as_str().unwrap()),
        Some(&bridge_task.id),
        zerohead_core::WakeReason::Manual,
    )
    .unwrap();
    let spec_bridge = common::next_run(&mut specs).await;
    assert!(
        !spec_bridge.prompt.contains("## Invoked skill")
            && !spec_bridge.prompt.contains("BRIDGE_TRIAGE_BODY"),
        "bridge-originated task must not inject skill once `bridge` is removed from surfaces"
    );

    server.stop().await;
}

#[tokio::test]
async fn tasks_and_assistants_expand_harness_commands_and_reject_native_passthrough() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    // Create a disk harness command for Claude Code and refresh cache.
    let root = server.dir.path().join("home/.claude/commands");
    fs::create_dir_all(&root).unwrap();
    fs::write(root.join("disk-audit.md"), "DISK_AUDIT_PLAYBOOK $ARGUMENTS").unwrap();
    client
        .ok(
            "harness.commands",
            json!({"harness":"claude_code","refresh":true}),
        )
        .await;

    let co_id = company(&mut client, "Example").await;
    let codex_agent = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"CodexDev","title":"Dev","adapter":"codex"}),
        )
        .await["agent"]["id"]
        .clone();
    let claude_agent = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"ClaudeDev","title":"Dev","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();
    let paused_codex = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"PausedCodex","title":"Dev","adapter":"codex","paused":true}),
        )
        .await["agent"]["id"]
        .clone();

    // 1. Codex built-in `/codex:review` on Task injects `## Invoked skill` at wakeup.
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/codex:review","assignee_agent_id":codex_agent}),
        )
        .await;
    let codex_spec = common::next_run(&mut specs).await;
    assert!(codex_spec.prompt.contains("## Invoked skill"));
    assert!(codex_spec.prompt.contains("Review the changes"));

    // 2. Claude disk harness command `/claude:disk-audit` injects disk prompt at wakeup.
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/claude:disk-audit auth","assignee_agent_id":claude_agent}),
        )
        .await;
    let claude_spec = common::next_run(&mut specs).await;
    assert!(claude_spec.prompt.contains("## Invoked skill"));
    assert!(claude_spec.prompt.contains("DISK_AUDIT_PLAYBOOK auth"));
    // Stop ClaudeDev so we can test reassignment to it below.
    let _ = run(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id,"agent_id":claude_agent}),
        "/stop",
    )
    .await;
    tokio::time::sleep(Duration::from_millis(50)).await;

    // 3. Codex `/codex:review` task reassigned to Claude agent skips injection (adapter mismatch).
    let reassigned = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/codex:review","assignee_agent_id":paused_codex}),
        )
        .await["task"]["id"]
        .clone();
    client
        .ok(
            "tasks.update",
            json!({"company_id":co_id,"task_id":reassigned,"assignee_agent_id":claude_agent}),
        )
        .await;
    let mismatch_spec = common::next_run(&mut specs).await;
    assert!(
        !mismatch_spec.prompt.contains("Review the changes"),
        "codex harness command must not inject when reassigned to claude_code"
    );

    // 4. NativePassthrough (`/claude:review`) is rejected cleanly on Tasks & Assistants RPCs.
    let err = client
        .call(
            "tasks.create",
            json!({"company_id":co_id,"title":"/claude:review","assignee_agent_id":claude_agent}),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);

    let err = client
        .call(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":reassigned,"body":"/claude:review"}),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);

    let claude_assistant = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"ClaudeHelper","title":"Assistant","adapter":"claude_code","independent":true,"paused":true}),
        )
        .await["agent"]["id"]
        .clone();

    let claude_thread =
        client.thread(&co_id, &claude_assistant, "Hello").await["chat"]["task_id"].clone();
    let err = client
        .call(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":claude_thread,"body":"/claude:review"}),
        )
        .await
        .unwrap_err();
    assert_eq!(err.code, ErrorCode::Invalid);

    server.stop().await;
}

#[tokio::test]
async fn failed_run_retains_task_skill_and_coalesced_comments_preserve_invoked_skill() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let db = server.server.store().company(&cid).unwrap();
    let worker_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let worker = AgentId::from(worker_id.as_str().unwrap());

    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/audit.md",
                "frontmatter":{"name":"Audit"},
                "body":"AUDIT_SKILL_MARKER $ARGUMENTS"
            }),
        )
        .await;

    // (a) Task created with `/audit`, prior run FAILED -> retry run still injects task's invoked skill.
    let task_id = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/audit retry-check","assignee_agent_id":worker_id}),
        )
        .await["task"]["id"]
        .clone();
    let tid = zerohead_core::TaskId::from(task_id.as_str().unwrap());
    // Simulate a failed first run (e.g. before fallback retry).
    let r1 = server.seed_run(&db, &worker, Some(&tid), None).await;
    db.finish_run(
        &r1.id,
        zerohead_store::RunFinish {
            status: zerohead_core::RunStatus::Failed,
            exit_code: Some(1),
            error: Some("provider 503".into()),
            result_text: None,
        },
    )
    .unwrap();
    // Queue retry wakeup and resume agent -> task skill must STILL inject!
    db.add_wakeup(&worker, Some(&tid), zerohead_core::WakeReason::Manual)
        .unwrap();
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":worker_id,"status":"active"}),
        )
        .await;
    let retry_spec = common::next_run(&mut specs).await;
    assert!(
        retry_spec.prompt.contains("AUDIT_SKILL_MARKER retry-check"),
        "fallback/retry after failed run must still inject task skill"
    );
    // Cancel active run on Worker.
    let _ = run(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id,"agent_id":worker_id}),
        "/stop",
    )
    .await;
    tokio::time::timeout(common::PATIENCE, server.server.engine().idle())
        .await
        .unwrap();

    // (b) Coalesced comment window on an Assistant: `/personal:p-audit` followed by plain user
    // follow-up and `/cost` system notice.
    let assistant_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Helper","title":"Assistant","adapter":"claude_code","independent":true,"paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    client
        .ok(
            "personal_skills.save",
            json!({
                "path":"skills/p-audit.md",
                "frontmatter":{"name":"Personal Audit"},
                "body":"PERSONAL_AUDIT_MARKER $ARGUMENTS"
            }),
        )
        .await;
    let thread_id = client
        .thread(&co_id, &assistant_id, "/personal:p-audit coalesced")
        .await["chat"]["task_id"]
        .clone();
    client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":thread_id,"body":"also check edge cases"}),
        )
        .await;
    client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":thread_id,"body":"/cost"}),
        )
        .await;
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":assistant_id,"status":"active"}),
        )
        .await;
    let coalesced_spec = common::next_run(&mut specs).await;
    assert!(
        coalesced_spec
            .prompt
            .contains("PERSONAL_AUDIT_MARKER coalesced"),
        "follow-up plain comment and /cost notice must not suppress preceding /personal:p-audit invocation"
    );

    server.stop().await;
}

#[tokio::test]
async fn failed_before_launch_run_does_not_record_skill_usage() {
    let server = TestServer::start().await;
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let db = server.server.store().company(&cid).unwrap();
    let project_id = client
        .ok(
            "projects.create",
            json!({"company_id":co_id,"name":"Missing","path":std::env::temp_dir().join("nonexistent/zerohead/path/xyz")}),
        )
        .await["project"]["id"]
        .clone();
    let worker_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/check.md",
                "frontmatter":{"name":"Check"},
                "body":"CHECK_BODY"
            }),
        )
        .await;

    let task_id = client
        .ok(
            "tasks.create",
            json!({
                "company_id":co_id,"title":"/check run",
                "assignee_agent_id":worker_id,"project_id":project_id
            }),
        )
        .await["task"]["id"]
        .clone();
    let tid = zerohead_core::TaskId::from(task_id.as_str().unwrap());

    // Wait for the run to fail before adapter launch (missing project folder).
    let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
    let failed_run_id = loop {
        let runs = db
            .list_runs(
                &zerohead_store::RunFilter {
                    task_id: Some(tid.clone()),
                    ..Default::default()
                },
                5,
            )
            .unwrap();
        if let Some(run) = runs
            .into_iter()
            .find(|r| r.status == zerohead_core::RunStatus::Failed)
        {
            break run.id;
        }
        assert!(
            tokio::time::Instant::now() < deadline,
            "timed out waiting for pre-launch failed run"
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    };

    assert!(
        db.list_skill_uses_for_run(&failed_run_id)
            .unwrap()
            .is_empty(),
        "run that failed before adapter launch must not record skill usage"
    );

    server.stop().await;
}

#[tokio::test]
async fn cost_command_distinguishes_unpriced_and_mixed_usage() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let db = server.server.store().company(&cid).unwrap();
    let agent_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let aid = AgentId::from(agent_id.as_str().unwrap());
    let task_id = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Work","assignee_agent_id":agent_id}),
        )
        .await["task"]["id"]
        .clone();

    // Insert one unpriced cost row.
    let tid = zerohead_core::TaskId::from(task_id.as_str().unwrap());
    let r1 = server.seed_run(&db, &aid, Some(&tid), None).await;
    db.finish_run(
        &r1.id,
        zerohead_store::RunFinish {
            status: zerohead_core::RunStatus::Succeeded,
            exit_code: Some(0),
            error: None,
            result_text: Some("ok".into()),
        },
    )
    .unwrap();
    db.insert_cost(&zerohead_store::NewCost {
        run_id: &r1.id,
        agent_id: &aid,
        adapter: AdapterKind::ClaudeCode,
        model: None,
        input_tokens: 120,
        output_tokens: 40,
        cost_e7: None,
    })
    .unwrap();

    let ctx = json!({"surface":"tasks","company_id":co_id,"task_id":task_id});
    let unpriced_notice = run(&mut client, &ctx, "/cost").await["notice"]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(
        unpriced_notice.contains("Cost: unavailable (unpriced)"),
        "expected unavailable (unpriced), got: {unpriced_notice}"
    );
    assert!(!unpriced_notice.contains("$0.0000"));

    // Add a priced cost row -> mixed formatting.
    db.insert_cost(&zerohead_store::NewCost {
        run_id: &r1.id,
        agent_id: &aid,
        adapter: AdapterKind::ClaudeCode,
        model: None,
        input_tokens: 80,
        output_tokens: 20,
        cost_e7: Some(2_500_000),
    })
    .unwrap();
    let mixed_notice = run(&mut client, &ctx, "/cost").await["notice"]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(
        mixed_notice.contains("Cost: $0.2500 (+ 1 unpriced)"),
        "expected mixed cost notice, got: {mixed_notice}"
    );

    server.stop().await;
}

#[tokio::test]
async fn codex_mode_change_clears_bypass_approvals_and_sandbox() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;
    let co_id = company(&mut client, "Example").await;
    let agent_id = client
        .ok(
            "agents.create",
            json!({
                "company_id":co_id,"name":"Codex","title":"Dev","adapter":"codex","paused":true,
                "adapter_config":{"sandbox":"danger-full-access","bypass_approvals_and_sandbox":true}
            }),
        )
        .await["agent"]["id"]
        .clone();
    let ctx = json!({"surface":"tasks","company_id":co_id,"agent_id":agent_id});
    let confirm = run(&mut client, &ctx, "/mode read-only").await;
    assert_eq!(confirm["kind"], "confirm_required");
    let done = client
        .ok("slash.execute", confirm["action_payload"].clone())
        .await;
    assert_eq!(done["outcome"]["kind"], "control_notice");

    let fetched = client
        .ok(
            "agents.get",
            json!({"company_id":co_id,"agent_id":agent_id}),
        )
        .await;
    let cfg = &fetched["agent"]["adapter_config"];
    assert_eq!(cfg["sandbox"], json!("read-only"));
    assert_ne!(
        cfg.get("bypass_approvals_and_sandbox"),
        Some(&json!(true)),
        "confirming /mode read-only must clear bypass_approvals_and_sandbox"
    );

    // Resume and run a task: the Codex RunSpec passed to the runner must enforce read-only
    // without bypass_approvals_and_sandbox.
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":agent_id,"status":"active"}),
        )
        .await;
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Inspect repo","assignee_agent_id":agent_id}),
        )
        .await;
    let spec = common::next_run(&mut specs).await;
    assert_eq!(spec.config["sandbox"], json!("read-only"));
    assert_ne!(
        spec.config.get("bypass_approvals_and_sandbox"),
        Some(&json!(true))
    );

    server.stop().await;
}

#[tokio::test]
async fn skills_command_omits_team_skills_and_body_excerpts_on_shared_surfaces() {
    let server = TestServer::start_unconnected().await;
    let mut client = server.client().await;
    let co_id = company(&mut client, "Example").await;
    let team_id = client
        .ok(
            "teams.create",
            json!({"company_id":co_id,"name":"SecretOps"}),
        )
        .await["team"]["id"]
        .clone();
    let agent_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    client
        .ok(
            "agents.update",
            json!({"company_id":co_id,"agent_id":agent_id,"team_id":team_id}),
        )
        .await;
    let task_id = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"Shared task","assignee_agent_id":agent_id}),
        )
        .await["task"]["id"]
        .clone();

    const TEAM_BODY_MARKER: &str = "TEAM_SECRET_BODY_MARKER_7711";
    const COMPANY_BODY_MARKER: &str = "COMPANY_BODY_EXCERPT_MARKER_8822";
    let team_path = format!("teams/{}/skills/ops.md", team_id.as_str().unwrap());
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":team_path,
                "frontmatter":{"name":"Ops"},
                "body": format!("{TEAM_BODY_MARKER} internal team steps.")
            }),
        )
        .await;
    // Descriptionless company skill: name is shown, but body-derived when_to_use must not appear.
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/deploy.md",
                "frontmatter":{"name":"Deploy"},
                "body": format!("{COMPANY_BODY_MARKER} body instructions.")
            }),
        )
        .await;

    let comment = client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":task_id,"body":"/skills"}),
        )
        .await["comment"]["body"]
        .as_str()
        .unwrap()
        .to_owned();
    assert!(comment.contains("/deploy"));
    assert!(!comment.contains("/ops"));
    assert!(!comment.contains(TEAM_BODY_MARKER));
    assert!(!comment.contains(COMPANY_BODY_MARKER));

    server.stop().await;
}

#[tokio::test]
async fn agent_scoped_skill_reassignment_does_not_inject_second_agents_skill() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;
    let co_id = company(&mut client, "Example").await;

    let agent_a = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"SoloA","title":"A","adapter":"claude_code","independent":true,"paused":true}),
        )
        .await["agent"]["id"]
        .clone();
    let agent_b = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"SoloB","title":"B","adapter":"claude_code","independent":true}),
        )
        .await["agent"]["id"]
        .clone();

    // Both independent agents define a skill at the exact same relative path `skills/private.md`.
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"agent_id":agent_a,"path":"skills/private.md",
                "frontmatter":{"name":"Private A","when_to_use":"Use for private A work"},
                "body":"SOLO_A_SKILL_BODY"
            }),
        )
        .await;
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"agent_id":agent_b,"path":"skills/private.md",
                "frontmatter":{"name":"Private B","when_to_use":"Use for private B work"},
                "body":"SOLO_B_SKILL_BODY"
            }),
        )
        .await;

    let task = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/private run","assignee_agent_id":agent_a}),
        )
        .await["task"]
        .clone();
    assert_eq!(task["invocation"]["skill_scope"], "agent");
    assert_eq!(task["invocation"]["scope_agent_id"], agent_a);

    // Reassigning the task to SoloB must NOT inject SoloB's `skills/private.md`.
    client
        .ok(
            "tasks.update",
            json!({"company_id":co_id,"task_id":task["id"],"assignee_agent_id":agent_b}),
        )
        .await;
    let spec_b = common::next_run(&mut specs).await;
    assert!(
        !spec_b.prompt.contains("## Invoked skill")
            && !spec_b.prompt.contains("SOLO_A_SKILL_BODY")
            && !spec_b.prompt.contains("SOLO_B_SKILL_BODY"),
        "reassigned agent-scoped skill must not inject another agent's skill at the same path"
    );

    server.stop().await;
}

#[tokio::test]
async fn disk_codex_command_beats_builtin_and_catalog_omits_native_passthrough_off_chat() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    // Define a disk Codex `review` command overriding the built-in `review`.
    let codex_prompts = server.dir.path().join("home/.codex/prompts");
    fs::create_dir_all(&codex_prompts).unwrap();
    fs::write(
        codex_prompts.join("review.md"),
        "CUSTOM_DISK_CODEX_REVIEW_BODY $ARGUMENTS",
    )
    .unwrap();
    client
        .ok(
            "harness.commands",
            json!({"harness":"codex","refresh":true}),
        )
        .await;

    let co_id = company(&mut client, "Example").await;
    let codex_agent = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Codex","title":"Dev","adapter":"codex"}),
        )
        .await["agent"]["id"]
        .clone();
    let claude_agent = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Claude","title":"Dev","adapter":"claude_code","paused":true}),
        )
        .await["agent"]["id"]
        .clone();

    // (a) Disk-defined Codex `review` must beat built-in `review` at wakeup.
    client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/codex:review pr-99","assignee_agent_id":codex_agent}),
        )
        .await;
    let codex_spec = common::next_run(&mut specs).await;
    assert!(
        codex_spec
            .prompt
            .contains("CUSTOM_DISK_CODEX_REVIEW_BODY pr-99"),
        "disk Codex command must override built-in at wakeup: {}",
        codex_spec.prompt
    );

    // (b) `slash.catalog` for Tasks and Assistants must omit NativePassthrough commands,
    // bare unsupported native commands (e.g. `/review` on Claude without a matching skill) must be
    // rejected with `Command unavailable in this context.`, and genuinely unknown `/foo` commands
    // must still fall through as literal text.
    for surface in ["tasks", "assistants"] {
        let ctx = json!({"surface":surface,"company_id":co_id,"agent_id":claude_agent});
        let catalog = client.ok("slash.catalog", ctx.clone()).await;
        let entries = catalog["entries"].as_array().unwrap();
        assert!(
            entries
                .iter()
                .all(|e| e["execution_mode"] != "native_passthrough"),
            "surface {surface} catalog must omit native_passthrough commands: {entries:?}"
        );

        let mut bare_native = ctx.clone();
        bare_native["input"] = json!("/review");
        let err = client.call("slash.execute", bare_native).await.unwrap_err();
        assert_eq!(err.code, ErrorCode::Invalid);
        assert_eq!(err.message, "Command unavailable in this context.");

        let unknown = run(&mut client, &ctx, "/definitelynotacommand arg").await;
        assert_eq!(unknown["kind"], "dispatch_ready");
        assert!(unknown.get("invocation").is_none());
        assert_eq!(
            unknown["expanded_prompt_preview"],
            "/definitelynotacommand arg"
        );
    }

    server.stop().await;
}

#[tokio::test]
async fn cancelled_skill_run_consumes_invocation() {
    let mut specs = None;
    let server = TestServer::start_with(|config| {
        specs = Some(common::HoldingAdapter::install(config));
    })
    .await;
    let mut specs = specs.unwrap();
    let mut client = server.client().await;

    let co_id = company(&mut client, "Example").await;
    let cid = CompanyId::from(co_id.as_str().unwrap());
    let db = server.server.store().company(&cid).unwrap();
    let worker_id = client
        .ok(
            "agents.create",
            json!({"company_id":co_id,"name":"Worker","title":"Dev","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();
    client
        .ok(
            "skills.save",
            json!({
                "company_id":co_id,"path":"skills/once.md",
                "frontmatter":{"name":"Once","description":"Run once"},
                "body":"CANCELLED_ONCE_BODY"
            }),
        )
        .await;

    let task_id = client
        .ok(
            "tasks.create",
            json!({"company_id":co_id,"title":"/once start","assignee_agent_id":worker_id}),
        )
        .await["task"]["id"]
        .clone();
    let first_spec = common::next_run(&mut specs).await;
    assert!(first_spec.prompt.contains("CANCELLED_ONCE_BODY"));
    let first_run_id = zerohead_core::RunId::from(first_spec.run_id.clone());
    wait_for_run_started(&db, &first_run_id).await;

    // Explicitly cancel the skill run via /stop.
    let stop = run(
        &mut client,
        &json!({"surface":"tasks","company_id":co_id,"task_id":task_id}),
        "/stop",
    )
    .await;
    assert_eq!(stop["kind"], "control_notice");
    // Wait until the cancelled run finishes in DB.
    let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
    loop {
        if db.get_run(&first_run_id).unwrap().status == zerohead_core::RunStatus::Cancelled {
            break;
        }
        assert!(tokio::time::Instant::now() < deadline);
        tokio::time::sleep(Duration::from_millis(15)).await;
    }

    // Subsequent ordinary comment must NOT replay the cancelled `/once` skill.
    client
        .ok(
            "tasks.comment",
            json!({"company_id":co_id,"task_id":task_id,"body":"plain follow up"}),
        )
        .await;
    let second_spec = common::next_run(&mut specs).await;
    assert!(
        !second_spec.prompt.contains("## Invoked skill")
            && !second_spec.prompt.contains("CANCELLED_ONCE_BODY"),
        "cancelled skill run must consume the invocation so ordinary follow-up does not replay it"
    );

    server.stop().await;
}

#[tokio::test]
async fn chat_commands_affect_only_this_conversation_and_both_skill_surfaces_run_here() {
    let mut specs = None;
    let server =
        TestServer::start_with(|cfg| specs = Some(common::HoldingAdapter::install(cfg))).await;
    let mut c = server.client().await;
    let id = company(&mut c, "Acme").await;
    let bot = c
        .ok(
            "agents.create",
            json!({"company_id":id,"name":"Ada","title":"Helper","adapter":"claude_code"}),
        )
        .await["agent"]["id"]
        .clone();
    let task = c
        .ok("bot_chats.open", json!({"company_id":id,"agent_id":bot}))
        .await["chat"]["task_id"]
        .clone();
    let say = |generation: i64, body: &str| json!({"company_id":id,"task_id":task,"generation":generation,"key":body,"body":body});
    let mut ctx = json!({"surface":"assistants","company_id":id,"agent_id":bot});
    let catalog = c.ok("slash.catalog", ctx.clone()).await;
    let clear: Vec<_> = catalog["entries"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|e| e["qualified_name"] == "clear")
        .collect();
    assert_eq!(clear.len(), 1);
    assert_eq!(clear[0]["description"], "Delete the messages of this chat");
    ctx["task_id"] = task.clone();
    assert_eq!(
        run(&mut c, &ctx, "/clear").await["notice"],
        "There are no messages to delete."
    );
    let model = c.ok("bot_chats.send", say(1, "/model opus")).await;
    assert_eq!(model["chat"]["model"]["model"], "opus");
    let effort = c.ok("bot_chats.send", say(1, "/effort high")).await;
    assert_eq!(effort["chat"]["model"]["effort"], "high");
    c.ok("bot_chats.send", say(1, "/cost")).await;
    let get = json!({"company_id":id,"task_id":task});
    // The revision is a clock, so it goes on when nothing changed.
    let still = |mut page: Value| {
        page.as_object_mut().unwrap().remove("revision").unwrap();
        page
    };
    let before = still(c.ok("bot_chats.entries", get.clone()).await);
    let notice = run(&mut c, &ctx, "/clear").await;
    let refused = c
        .call("bot_chats.send", say(1, "/clear"))
        .await
        .unwrap_err();
    assert!(refused.message.contains("ask you first"));
    assert_eq!(notice["notice"], refused.message);
    assert_eq!(still(c.ok("bot_chats.entries", get).await), before);
    assert_eq!(
        c.ok("bot_chats.send", say(1, "/new")).await["chat"]["generation"],
        2
    );
    let mut specs = specs.unwrap();
    assert!(specs.try_recv().is_err());
    for surface in ["chat", "assistants"] {
        let slug = format!("review-{surface}");
        c.ok("skills.save",json!({"company_id":id,"path":format!("skills/{slug}.md"),"frontmatter":{"name":slug,"surfaces":[surface]},"body":"zqplaybook"})).await;
        c.ok("bot_chats.send", say(2, &format!("/{slug}"))).await;
        let spec = common::next_run(&mut specs).await;
        assert!(spec.prompt.contains("zqplaybook"));
        c.ok("bot_chats.stop", json!({"company_id":id,"task_id":task}))
            .await;
    }
    server.stop().await;
}
