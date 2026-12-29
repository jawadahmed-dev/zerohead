use anyhow::{Result, ensure};
use serde_json::{Value, json};
use zerohead_core::{
    Actor, Agent, AgentId, AgentStatus, Purpose, Run, RunStatus, Task, TaskId, TaskKind,
    TaskStatus, enum_str,
    rpc::{AgentResult, Empty, RunsListResult, TasksCommentsResult, TasksListResult},
};

use super::{
    Owner, Usage,
    display::{json_line, row, safe, words},
};

fn name<'a>(agents: &'a [Agent], id: &'a AgentId) -> &'a str {
    agents
        .iter()
        .find(|a| &a.id == id)
        .map_or(id.as_str(), |a| &a.name)
}

fn assignee<'a>(agents: &'a [Agent], task: &'a Task) -> &'a str {
    if task.kind == TaskKind::Personal {
        return "You";
    }
    if let Some(id) = &task.assignee_agent_id {
        return name(agents, id);
    }
    if task.assignee_team_id.is_some() {
        "Team"
    } else {
        "Unassigned"
    }
}

fn state(task: &Task) -> &'static str {
    match task.status {
        TaskStatus::Backlog => "Backlog",
        TaskStatus::Todo => "To do",
        TaskStatus::InProgress => "In progress",
        TaskStatus::InReview => "In review",
        TaskStatus::Blocked => "Blocked",
        TaskStatus::Done => "Done",
        TaskStatus::Cancelled => "Stopped",
    }
}

fn task_row(task: &Task) -> Value {
    json!({"id":task.id, "number":task.number, "title":task.title, "status":task.status,
        "kind":task.kind, "agent_id":task.assignee_agent_id, "team_id":task.assignee_team_id})
}

impl Owner<'_> {
    async fn tasks(&self, chats: bool) -> Result<Vec<Task>> {
        let result: TasksListResult = self
            .client
            .call(
                "tasks.list",
                &json!({"company_id":self.company.id,"include_chat":chats}),
            )
            .await?;
        Ok(result.tasks)
    }

    async fn task(&self, number: i64, chats: bool) -> Result<Task> {
        self.tasks(chats)
            .await?
            .into_iter()
            .find(|t| t.number == number)
            .ok_or_else(|| Usage(format!("No task #{number} here. Check `zerohead tasks`.")).into())
    }

    // runs.list always includes every active run in addition to the requested history.
    async fn running(&self) -> Result<Vec<Run>> {
        let result: RunsListResult = self
            .client
            .call(
                "runs.list",
                &json!({"company_id":self.company.id,"limit":1}),
            )
            .await?;
        Ok(result
            .runs
            .into_iter()
            .filter(|r| matches!(r.status, RunStatus::Queued | RunStatus::Running))
            .collect())
    }

    pub(super) async fn show_agents(&self, json: bool) -> Result<()> {
        let agents = self.agents().await?;
        let running = self.running().await?;
        let count = |a: &Agent| running.iter().filter(|r| r.agent_id == a.id).count();
        if json {
            let rows: Vec<_> = agents.iter().map(|a| json!({"id":a.id,"name":a.name,"title":a.title,
                "adapter":a.adapter,"status":a.status,"held":!a.holds.is_empty(),"running":count(a)})).collect();
            json_line(json!({"company_id":self.company.id,"agents":rows}));
        } else {
            let widths = [20, 14, 13, 27];
            row(widths, ["Agent", "State", "Runs on", "What it does"]);
            for agent in &agents {
                let state = match count(agent) {
                    0 if agent.status == AgentStatus::Paused => "Paused".into(),
                    0 if !agent.holds.is_empty() => "Held".into(),
                    0 => "Idle".into(),
                    1 => "Working".into(),
                    n => format!("{n} runs"),
                };
                row(
                    widths,
                    [
                        &agent.name,
                        &state,
                        &enum_str(&agent.adapter).replace('_', " "),
                        &agent.title,
                    ],
                );
            }
        }
        Ok(())
    }

    pub(super) async fn show_tasks(&self, json: bool) -> Result<()> {
        let tasks = self.tasks(false).await?;
        if json {
            json_line(
                json!({"company_id":self.company.id,"tasks":tasks.iter().map(task_row).collect::<Vec<_>>()}),
            );
        } else {
            let agents = self.agents().await?;
            let widths = [8, 12, 18, 36];
            row(widths, ["Number", "State", "Who", "Task"]);
            for task in &tasks {
                row(
                    widths,
                    [
                        &task.number.to_string(),
                        state(task),
                        assignee(&agents, task),
                        &task.title,
                    ],
                );
            }
        }
        Ok(())
    }

    pub(super) async fn show_task(&self, number: i64, json: bool) -> Result<()> {
        let task = self.task(number, false).await?;
        let params = json!({"company_id":self.company.id,"task_id":task.id});
        let comments: TasksCommentsResult = self.client.call("tasks.comments", &params).await?;
        let runs: RunsListResult = self.client.call("runs.list", &params).await?;
        let latest = runs
            .runs
            .iter()
            .find(|r| r.purpose != Some(Purpose::Summary) && r.finished_at.is_some());
        if json {
            let mut detail = task_row(&task);
            detail["description"] = json!(task.description);
            let comments: Vec<_> = comments
                .comments
                .iter()
                .map(|c| json!({"author":c.author,"body":c.body,"created_at":c.created_at}))
                .collect();
            let last = latest
                .map(|r| json!({"id":r.id,"status":r.status,"text":r.result_text,"error":r.error}));
            json_line(
                json!({"company_id":self.company.id,"task":detail,"comments":comments,"last_run":last}),
            );
        } else {
            let agents = self.agents().await?;
            println!("#{number}  {}", safe(&task.title));
            println!("{} · {}", state(&task), safe(assignee(&agents, &task)));
            if !task.description.is_empty() {
                words(&task.description);
            }
            if let Some(run) = latest {
                println!("Latest run: {}", enum_str(&run.status).replace('_', " "));
                for text in [&run.result_text, &run.error].into_iter().flatten() {
                    words(text);
                }
            }
            for comment in comments.comments {
                let author = match &comment.author {
                    Actor::User => "You",
                    Actor::System => "zerohead",
                    Actor::Agent(id) => name(&agents, id),
                };
                println!("{}:", safe(author));
                words(&comment.body);
            }
        }
        Ok(())
    }

    pub(super) async fn show_running(&self, json: bool) -> Result<()> {
        let runs = self.running().await?;
        let tasks = self.tasks(true).await?;
        let agents = self.agents().await?;
        let mut rows = Vec::new();
        let widths = [20, 9, 9, 36];
        if !json {
            row(widths, ["Agent", "State", "Number", "Work"]);
        }
        for run in runs {
            let task = tasks.iter().find(|t| Some(&t.id) == run.task_id.as_ref());
            let number = task.map(|t| t.number);
            let agent = name(&agents, &run.agent_id);
            let title = match task {
                Some(t) if t.kind == TaskKind::Chat => "Chat",
                Some(t) => &t.title,
                None => "Check-in",
            };
            if json {
                rows.push(
                    json!({"id":run.id,"agent_id":run.agent_id,"agent":agent,"task_id":run.task_id,
                    "number":number,"title":title,"status":run.status,"started_at":run.started_at}),
                );
            } else {
                row(
                    widths,
                    [
                        agent,
                        &enum_str(&run.status),
                        &number.map(|n| n.to_string()).unwrap_or_default(),
                        title,
                    ],
                );
            }
        }
        if json {
            json_line(json!({"company_id":self.company.id,"running":rows}));
        }
        Ok(())
    }

    pub(super) async fn stop(&self, target: Option<&str>) -> Result<()> {
        enum Target {
            All,
            Task(TaskId),
            Agent(AgentId),
        }
        let target = match target {
            None => Target::All,
            Some(s) => match s.strip_prefix('#').unwrap_or(s).parse::<i64>() {
                Ok(n) => Target::Task(self.task(n, true).await?.id),
                Err(_) => Target::Agent(self.agent(s).await?.id),
            },
        };
        let mut stopped = 0;
        let mut failed = 0;
        for run in self.running().await? {
            match &target {
                Target::Task(id) if Some(id) != run.task_id.as_ref() => continue,
                Target::Agent(id) if id != &run.agent_id => continue,
                _ => (),
            }
            let params = json!({"company_id":self.company.id,"run_id":run.id});
            match self.client.call::<_, Empty>("runs.cancel", &params).await {
                Ok(_) => stopped += 1,
                Err(e) => {
                    failed += 1;
                    eprintln!("{}", safe(&e.to_string()));
                }
            }
        }
        println!("Runs asked to stop: {stopped}.");
        ensure!(
            failed == 0,
            "Could not stop {failed} runs. Check `zerohead running`."
        );
        Ok(())
    }

    pub(super) async fn create(
        &self,
        name: String,
        title: String,
        process: Option<String>,
        http: Option<String>,
        paused: bool,
    ) -> Result<()> {
        let (adapter, config) = match (process, http) {
            (Some(path), None) => ("process", json!({"command":path})),
            (None, Some(url)) => ("http", json!({"url":url})),
            _ => unreachable!("clap requires exactly one adapter"),
        };
        let result: AgentResult = self.client.call("agents.create", &json!({"company_id":self.company.id,
            "name":name,"title":title,"adapter":adapter,"adapter_config":config,"paused":paused,"introduce":false})).await?;
        println!(
            "Created {} ({}).",
            safe(&result.agent.name),
            safe(result.agent.id.as_str())
        );
        Ok(())
    }
}
