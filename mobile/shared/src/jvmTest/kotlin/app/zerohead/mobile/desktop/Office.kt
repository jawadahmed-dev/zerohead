package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.agentJson
import app.zerohead.mobile.screens.taskJson

private const val MIN = 60_000L
private const val HOUR = 60 * MIN
private const val DAY = 24 * HOUR

private fun run(id: String, agent: String, task: String?, status: String, ago: Long, took: Long = 4 * MIN, more: String = "") =
    """{"id":"$id","agent_id":"$agent","task_id":${task?.let { "\"$it\"" }},"status":"$status","started_at":${NOW - ago},"created_at":${NOW - ago}""" +
        (if (status == "running" || status == "queued") "" else ""","finished_at":${NOW - ago + took}""") + "$more}"

private fun routine(id: String, title: String, agent: String, schedule: String, due: Long, more: String = "") =
    """{"id":"$id","title":"$title","instructions":"Look at what came in and answer what you can.\n\nList the rest for me.","agent_id":"$agent","schedule":$schedule,"time_zone":"Europe/Brussels","paused":false,"notify":"each_time","next_due_at":${NOW + due}$more}"""

internal val ADA = agentJson("a1", "Ada", "Leads the workshop", ""","instructions":"Read company memory before you plan.\n\nAsk me before anything is ordered.","trust":"trusted","heartbeat_interval_s":3600""")
    .replace("\"adapter_config\":{}", """"adapter_config":{"model":"opus","effort":"high","env":{"PRESENT":{"set":true}}}""")

private val PEOPLE = listOf(
    ADA,
    agentJson("a2", "Bo", "Buys what the workshop needs", ""","reports_to":"a1""""),
    agentJson("a3", "Kit", "Tests what is built", ""","reports_to":"a1""""),
    agentJson("a4", "Mo", "Draws the posters and the labels", ""","reports_to":"a1","team_id":"g1""""),
    agentJson("a5", "Nia", "Writes the website", ""","reports_to":"a1","team_id":"g1""""),
    agentJson("a6", "Sol", "Keeps the books", ""","independent":true,"trust":"low""""),
)

private const val TEAMS = """{"teams":[{"id":"g1","name":"Design","parent_agent_id":"a1","created_at":1},{"id":"g2","name":"Print","parent_team_id":"g1","created_at":2}]}"""

private val ROUTINES = listOf(
    routine("rt1", "Morning brief", "a1", """{"kind":"weekdays","at":"08:30","days":["mon","tue","wed","thu","fri"]}""", 14 * HOUR, ""","last_note":"It made a task.","last_at":${NOW - 5 * HOUR},"last_outcome":"created""""),
    routine("rt2", "Check the prices of the suppliers and write down what changed", "a2", """{"kind":"weekdays","at":"14:00","days":["mon","thu"]}""", 2 * DAY),
    routine("rt3", "Look at the shop's messages", "a5", """{"kind":"every_hours","hours":3}""", 40 * MIN),
    routine("rt4", "Friday numbers", "a6", """{"kind":"weekdays","at":"16:00","days":["fri"]}""", 3 * DAY),
    routine("rt5", "Water the test bench", "a3", """{"kind":"daily","at":"18:15"}""", 5 * HOUR, ""","paused":true""").replace("\"paused\":false,", ""),
)

private val PENDING = """{"id":"p1","kind":"external_action","title":"Send the order to the supplier","details":"","agent_id":"a2","run_id":"r5","task_id":"t1","status":"pending","created_at":${NOW - 2 * MIN},
    "external":{"connector_id":"k1","connector_name":"Gmail","tool":"send_email","arguments_summary":"to: orders@nordic.example, 30 housings"}},
    {"id":"p2","kind":"hire_agent","title":"Hire somebody for the shipping","details":"","agent_id":"a1","task_id":"t2","status":"pending","created_at":${NOW - 3 * HOUR},
    "hire":{"name":"Rae","title":"Books the couriers","adapter":"claude_code","instructions":"Compare couriers and book the cheapest one that arrives in time.","reason":"Shipping takes me an hour each day.","trust":"low"}}"""

private val DECIDED = """{"id":"p3","kind":"risky_step","title":"Delete the old test data","details":"It is **2 GB** and nobody used it since May.","agent_id":"a3","status":"approved","created_at":${NOW - DAY},"decided_by":"user","decided_at":${NOW - 20 * HOUR},"reason":"Keep the last month."},
    {"id":"p4","kind":"risky_step","title":"Answer the complaint about the late order","details":"I would offer a discount of 40%.","agent_id":"a5","status":"rejected","created_at":${NOW - 2 * DAY},"decided_by":"user","decided_at":${NOW - 2 * DAY + HOUR}}"""

private const val COSTS = """{"rows":[
    {"agent_id":"a1","cost_e7":620000000,"estimated_cost_e7":0,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
    {"agent_id":"a2","cost_e7":118000000,"estimated_cost_e7":2000000,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
    {"agent_id":"a3","cost_e7":44000000,"estimated_cost_e7":0,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
    {"agent_id":"a4","cost_e7":210500000,"estimated_cost_e7":0,"unpriced_input_tokens":0,"unpriced_output_tokens":0},
    {"agent_id":"a5","cost_e7":0,"estimated_cost_e7":0,"unpriced_input_tokens":182000,"unpriced_output_tokens":9400}]}"""

private const val DAYS = """{"rows":[
    {"day":"2026-12-27","cost_e7":320000000},{"day":"2026-12-28","cost_e7":512500000,"estimated_cost_e7":2000000},{"day":"2026-12-29","cost_e7":160000000,"unpriced_input_tokens":182000,"unpriced_output_tokens":9400}]}"""

/** A workshop with six agents, two teams, work of every kind and everything the screens under More can show. */
internal val OFFICE: Map<String, String> = ANSWERS + mapOf(
    "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":89"),
    "agents.list" to """{"agents":[${PEOPLE.joinToString(",")}]}""",
    "agents.list archived=true" to """{"agents":[${agentJson("a7", "Uma", "Answered the phone", ""","archived_at":${NOW - 3 * DAY}""")}]}""",
    "agents.list deleted=true" to """{"agents":[]}""",
    "agents.get" to """{"agent":$ADA}""",
    "agents.get agent_id=a2" to """{"agent":${PEOPLE[1]}}""",
    "agents.update" to """{"agent":$ADA}""",
    "agents.run_now" to "{}",
    "agents.arrange" to """{"agent_ids":[]}""",
    "teams.list" to TEAMS,
    "tasks.list" to """{"tasks":[${taskJson("t1", 1, "Order the parts", "blocked", "a2")},${taskJson("t2", 2, "Compare the prices of three suppliers", "in_progress", "a1")},
        ${taskJson("t3", 3, "Name the product", "done", "a1")},${taskJson("t4", 4, "Draw the poster for the open day", "in_progress", "a4", ""","created_by":"agent:a1"""")},
        ${taskJson("t5", 5, "Write the text of the first page", "todo", "a5", ""","created_by":"agent:a1","parent_task_id":"t4"""")},${taskJson("t6", 6, "Print the labels", "todo", null, ""","assignee_team_id":"g2","asked_agent_id":"a1"""")}]}""",
    "tasks.list routine_id=rt1" to """{"tasks":[${taskJson("t7", 7, "Morning brief — 29 Dec 2026", "done", "a1")},${taskJson("t8", 8, "Morning brief — 28 Dec 2026", "done", "a1")}]}""",
    "runs.list" to """{"runs":[
        ${run("r1", "a1", "t2", "running", 4 * MIN)},${run("r2", "a4", "t4", "running", 40_000)},
        ${run("r3", "a3", "t3", "failed", 2 * HOUR, more = ""","error":"The test bench did not answer after three tries.","seen_at":1,"cost_e7":1900000""")},
        ${run("r4", "a5", "t5", "succeeded", 3 * HOUR, 11 * MIN, ""","result_text":"The first page has its text: what we make, for whom, and how to order. Two pictures are still missing.","input_tokens":182000,"output_tokens":9400""")},
        ${run("r5", "a2", "t1", "succeeded", 4 * HOUR, 2 * MIN, ""","result_text":"I asked you about the order.","cost_e7":4700000""")},
        ${run("r6", "a1", null, "cancelled", 26 * HOUR, 8 * MIN, ""","estimated_cost_e7":2000000""")}]}""",
    "runs.list unseen_failed=true" to """{"runs":[]}""",
    "runs.get" to """{"run":${run("r4", "a5", "t5", "succeeded", 3 * HOUR, 11 * MIN, ""","cost_e7":3500000,"effective_adapter":"claude_code","effective_model":"opus","effective_effort":"high","session_id":"5f2c-11","exit_code":0,"input_tokens":182000,"output_tokens":9400,"result_text":"The first page has its text:\n\n- what we make\n- for whom\n- how to order\n\nTwo pictures are still missing. **Mo** can draw them."""")}}""",
    "runs.log" to """{"entries":[
        {"seq":1,"at":${NOW - 3 * HOUR},"event":{"type":"text","text":"I will read what we wrote before, and then the page."}},
        {"seq":2,"at":${NOW - 3 * HOUR + 5000},"event":{"type":"tool_call","name":"Read","summary":"pages/index.md","id":"c1"}},
        {"seq":3,"at":${NOW - 3 * HOUR + 6000},"event":{"type":"tool_result","name":"Read","ok":true,"summary":"120 lines","id":"c1"}},
        {"seq":4,"at":${NOW - 3 * HOUR + 9000},"event":{"type":"tool_call","name":"Read","summary":"pages/order.md","id":"c2"}},
        {"seq":5,"at":${NOW - 3 * HOUR + 9500},"event":{"type":"tool_result","name":"Read","ok":true,"summary":"44 lines","id":"c2"}},
        {"seq":6,"at":${NOW - 3 * HOUR + 60000},"event":{"type":"text","text":"The old text says nothing about who it is for, so I start with that."}},
        {"seq":7,"at":${NOW - 3 * HOUR + 90000},"event":{"type":"tool_call","name":"Edit","summary":"pages/index.md","id":"c3"}},
        {"seq":8,"at":${NOW - 3 * HOUR + 91000},"event":{"type":"tool_result","name":"Edit","ok":true,"summary":"changed","id":"c3"}}]}""",
    "skills.run_context" to """{"used_skills":[]}""",
    "attachments.list" to """{"attachments":[]}""",
    "approvals.list status=pending" to """{"approvals":[$PENDING]}""",
    "approvals.list" to """{"approvals":[$PENDING,$DECIDED]}""",
    "approvals.get" to """{"approval":${PENDING.substringBefore(",\n    {\"id\":\"p2\"")}}""",
    "inbox.list" to """{"unread_count":4,"needs_count":3,"items":[
        {"id":"i1","kind":"approval","title":"Send the order to the supplier","body":"to: orders@nordic.example","agent_id":"a2","approval_id":"p1","task_id":"t1","created_at":${NOW - 2 * MIN}},
        {"id":"i2","kind":"question","title":"Which colour should the housing be?","body":"Blue is **two weeks** faster. Grey is what we had last time, and what the pictures on the website show.","agent_id":"a1","task_id":"t2","created_at":${NOW - 20 * MIN}},
        {"id":"i3","kind":"decision","title":"Ship now or wait for the new label?","options":["Ship now","Wait"],"agent_id":"a1","created_at":${NOW - 50 * MIN}},
        {"id":"i4","kind":"review","title":"The price comparison is ready","body":"Nordic Parts is cheapest at 12.40 each, with shipping. Alpine Metal is a week faster and costs 14.10.\n\n| Who | Price |\n|---|---|\n| Nordic | 12.40 |\n| Alpine | 14.10 |","agent_id":"a1","task_id":"t2","run_id":"r4","created_at":${NOW - 2 * HOUR}},
        {"id":"i5","kind":"routine_result","title":"Morning brief","body":"Three things came in. I answered two.","agent_id":"a1","routine_id":"rt1","task_id":"t7","run_id":"r4","created_at":${NOW - 5 * HOUR}},
        {"id":"i6","kind":"failed_run","title":"Run failed","body":"The test bench did not answer after three tries.","agent_id":"a3","task_id":"t3","run_id":"r3","created_at":${NOW - DAY},"read_at":${NOW - DAY}}]}""",
    "budgets.list" to """{"budgets":[{"id":"b1","scope":"company","limit_e7":2000000000,"warn_percent":80,"hard_stop":true,"reservation_e7":5000000},
        {"id":"b2","scope":"agent","agent_id":"a1","limit_e7":700000000,"warn_percent":80,"hard_stop":true,"reservation_e7":5000000}]}""",
    "budgets.incidents" to """{"incidents":[{"id":"n1","budget_scope":"agent","budget_agent_id":"a1","kind":"warning","month":"2026-12","spend_e7":561000000,"limit_e7":700000000,"reservation_e7":0,"created_at":${NOW - DAY}},
        {"id":"n2","budget_scope":"company","kind":"blocked","agent_id":"a3","month":"2026-11","spend_e7":1998000000,"limit_e7":2000000000,"reservation_e7":5000000,"created_at":${NOW - 31 * DAY}}]}""",
    "costs.summary" to COSTS,
    "costs.summary group_by=day" to DAYS,
    "usage.windows" to """{"windows":[{"adapter":"claude_code","label":"five_hour","used_pct":62,"resets_at":${NOW + 2 * HOUR},"observed_at":${NOW - 4 * MIN}},{"adapter":"claude_code","label":"seven_day","used_pct":31,"resets_at":${NOW + 4 * DAY},"observed_at":${NOW - 4 * MIN}},
        {"adapter":"codex","label":"five_hour","used_pct":100,"resets_at":${NOW + HOUR},"observed_at":${NOW - 9 * MIN}}]}""",
    "fallback.cooldowns" to """{"cooldowns":[]}""",
    "routines.list" to """{"routines":[${ROUTINES.joinToString(",")}]}""",
    "routines.pause" to """{"routine":${ROUTINES[0].replace("\"paused\":false", "\"paused\":true")}}""",
    "routines.run_now" to """{"task":${taskJson("t11", 11, "Morning brief", "todo", "a1")},"routine":${ROUTINES[0]}}""",
    "projects.list" to """{"projects":[
        {"id":"pr1","name":"Website","path":"/home/jo/work/website","workspace_mode":"worktree","base_branch":"main","sandbox_mode":"local","updated_at":${NOW - HOUR}},
        {"id":"pr2","name":"Housing drawings","path":"/home/jo/work/housing/drawings","workspace_mode":"in_place","sandbox_mode":"local","updated_at":${NOW - 3 * DAY}},
        {"id":"pr3","name":"Shop","path":"/srv/shop","workspace_mode":"worktree","base_branch":"main","sandbox_mode":"docker","updated_at":${NOW - 9 * DAY}}]}""",
    "companies.settings" to """{"settings":{"default_workspace_mode":"worktree","granular_connector_access":false}}""",
    "activity.list" to """{"activity":[
        {"id":"c1","actor":"user","action":"task.created","entity_type":"task","entity_id":"t2","details":{"title":"Compare suppliers"},"created_at":${NOW - 3 * MIN}},
        {"id":"c2","actor":"agent:a1","action":"task.created","entity_type":"task","entity_id":"t4","details":{"title":"Draw the poster"},"created_at":${NOW - 30 * MIN}},
        {"id":"c3","actor":"agent:a3","action":"run.failed","entity_type":"run","entity_id":"r3","details":{},"created_at":${NOW - 2 * HOUR}},
        {"id":"c4","actor":"system","action":"agent.updated","entity_type":"agent","entity_id":"a2","details":{"status":"active"},"created_at":${NOW - 6 * HOUR}},
        {"id":"c5","actor":"user","action":"project.created","entity_type":"project","entity_id":"pr1","details":{"name":"Website"},"created_at":${NOW - DAY}}]}""",
    "lenses.list" to """[{"id":"l1","title":"The week","description":"What is open, and what it cost.","sections":[{"kind":"filtered_tasks"},{"kind":"spend_comparison"},{"kind":"agent_roster"}],"updated_at":1},{"id":"l2","title":"Design","sections":[{"kind":"agent_roster"}],"updated_at":1}]""",
    "lenses.evaluate" to """[{"kind":"entity_snapshot","title":"Recent tasks","refs":[{"kind":"task","id":"t2"},{"kind":"task","id":"t4"},{"kind":"task","id":"t5"}]},
        {"kind":"metric_table","title":"Agent spend","columns":["Agent","This week","Last week"],"rows":[["Ada","62.00","51.20"],["Bo","11.80","0.00"],["Mo","21.05","19.70"]],"footnote":"Only priced usage."},
        {"kind":"entity_snapshot","title":"Agents","refs":[{"kind":"agent","id":"a1"},{"kind":"agent","id":"a4"}]}]""",
    "bot_files.get" to """{"agent_id":"a1","revision":3,"company_read":false,"files":[{"path":"memory.md","approved":"Nordic Parts answers fastest by phone.","state":"saved"}]}""",
    "connectors.grants" to """{"grants":[]}""",
    "connectors.calls" to """{"calls":[]}""",
    "harness.models" to """{"catalogs":[]}""",
    "ui_blocks.list" to "[]",
    "browser.sessions" to """{"sessions":[]}""",
)
