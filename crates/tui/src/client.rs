//! What the terminal UI asks the computer, on top of the `/ws` client of `zerohead-client`.

use zerohead_core::connectors::{ConnectorsListParams, ConnectorsListResult};
use zerohead_core::governance::{
    Approval, ApprovalResult, ApprovalStatus, ApprovalsDecideParams, ApprovalsListParams,
    ApprovalsListResult, Budget, BudgetResult, BudgetsAcknowledgeFaultParams, BudgetsListParams,
    BudgetsListResult, BudgetsSetParams, CostGroup, CostsByTaskParams, CostsByTaskResult,
    CostsSummaryParams, CostsSummaryResult,
};
use zerohead_core::harness::{
    HarnessInfo, HarnessModels, HarnessModelsParams, HarnessModelsResult, OpenRouterModelsParams,
    OpenRouterModelsResult,
};
use zerohead_core::rpc::{
    AgentResult, AgentsCreateParams, AgentsListParams, AgentsListResult, AgentsRunNowParams,
    AgentsUpdateParams, CommentResult, CompaniesCreateParams, CompaniesListResult, CompanyResult,
    Empty, EventsSubscribeParams, EventsUnsubscribeParams, HarnessWaitingParams,
    HarnessWaitingResult, HarnessesResult, MemoryApproveParams, MemoryChangeDiffParams,
    MemoryChangeDiffResult, MemoryChangeResult, MemoryChangesParams, MemoryChangesResult,
    MemoryDeleteParams, MemoryListParams, MemoryListResult, MemoryPageResult,
    MemoryProposalsParams, MemoryProposalsResult, MemoryReadParams, MemoryRejectParams,
    MemorySearchParams, MemorySearchResult, MemoryUndoParams, MemoryWriteParams, MemoryWriteResult,
    ProjectResult, ProjectsCreateParams, ProjectsListParams, ProjectsListResult,
    ProjectsUpdateParams, RunResult, RunsCancelParams, RunsListParams, RunsListResult,
    RunsLogParams, RunsLogResult, RunsMarkSeenParams, TaskResult, TasksCommentParams,
    TasksCommentsParams, TasksCommentsResult, TasksCreateParams, TasksListParams, TasksListResult,
    TasksUpdateParams,
};
use zerohead_core::{
    AdapterKind, Agent, AgentStatus, CompaniesExportParams, CompaniesExportResult,
    CompaniesImportParams, Company, CompanyId, FsCreateDirParams, FsCreateDirResult,
    FsListDirsParams, FsListDirsResult, ImportResult, MemoryChange, MemoryPage, MemorySearchHit,
    OpenRouterStatus, OpenRouterWaitingParams, OpenRouterWaitingResult, Project, Run, RunId,
    RunLogEntry, RunStatus, Task, TaskComment, TemplateSummary, TemplatesListResult,
};

use crate::TuiError;
use crate::state::{self, CompanyData, unconnected_tools};

pub use zerohead_client::{RpcClient, ServerMessage, SocketFlags};

const SEEN_MARK_API_LEVEL: u32 = 2;
const TASK_COSTS_API_LEVEL: u32 = 3;
const HARNESS_API_LEVEL: u32 = 4;

/// The terminal UI's own calls on an [`RpcClient`].
// Only `RpcClient` implements it, so whether a call's future is `Send` is known where it is made.
#[allow(async_fn_in_trait)]
pub trait TuiCalls {
    fn can_change_settings(&self) -> bool;

    async fn load_companies(&self) -> Result<Vec<Company>, TuiError>;

    async fn create_company(&self, params: &CompaniesCreateParams) -> Result<Company, TuiError>;

    async fn load_templates(&self, api_level: u32) -> Result<Vec<TemplateSummary>, TuiError>;

    async fn import_company(
        &self,
        params: &CompaniesImportParams,
    ) -> Result<ImportResult, TuiError>;

    async fn export_company(
        &self,
        params: &CompaniesExportParams,
    ) -> Result<CompaniesExportResult, TuiError>;

    async fn decide_approval(&self, params: &ApprovalsDecideParams) -> Result<Approval, TuiError>;

    async fn acknowledge_spend_fault(
        &self,
        params: &BudgetsAcknowledgeFaultParams,
    ) -> Result<(), TuiError>;

    async fn set_budget(&self, params: &BudgetsSetParams) -> Result<Budget, TuiError>;

    async fn create_task(&self, params: &TasksCreateParams) -> Result<Task, TuiError>;

    async fn update_task(&self, params: &TasksUpdateParams) -> Result<Task, TuiError>;

    async fn comment_task(&self, params: &TasksCommentParams) -> Result<TaskComment, TuiError>;

    async fn worktree_diff(
        &self,
        params: &zerohead_core::TasksWorktreeDiffParams,
    ) -> Result<Option<zerohead_core::WorktreeDiff>, TuiError>;

    async fn worktree_merge(
        &self,
        params: &zerohead_core::TasksWorktreeMergeParams,
    ) -> Result<zerohead_core::WorktreeMergeResult, TuiError>;

    async fn worktree_discard(
        &self,
        params: &zerohead_core::TasksWorktreeDiscardParams,
    ) -> Result<zerohead_core::TasksWorktreeDiscardResult, TuiError>;

    async fn load_comments(
        &self,
        params: &TasksCommentsParams,
    ) -> Result<Vec<TaskComment>, TuiError>;

    async fn load_attachments(
        &self,
        params: &zerohead_core::AttachmentsListParams,
    ) -> Result<Vec<zerohead_core::Attachment>, TuiError>;

    async fn mark_seen(&self, params: &RunsMarkSeenParams) -> Result<Run, TuiError>;

    async fn cancel_run(&self, params: &RunsCancelParams) -> Result<(), TuiError>;

    async fn load_approvals(&self, params: &ApprovalsListParams)
    -> Result<Vec<Approval>, TuiError>;

    async fn load_approval(
        &self,
        params: &zerohead_core::governance::ApprovalsGetParams,
    ) -> Result<Approval, TuiError>;

    async fn run_now(&self, params: &AgentsRunNowParams) -> Result<(), TuiError>;

    async fn create_agent(&self, params: &AgentsCreateParams) -> Result<Agent, TuiError>;

    async fn update_agent(&self, params: &AgentsUpdateParams) -> Result<Agent, TuiError>;

    /// `agents.archive` and `agents.restore` answer the agent; `agents.delete` answers nothing.
    async fn agent_lifecycle(
        &self,
        action: crate::team::Lifecycle,
        params: &zerohead_core::rpc::AgentsGetParams,
    ) -> Result<Option<Agent>, TuiError>;

    async fn create_project(&self, params: &ProjectsCreateParams) -> Result<Project, TuiError>;

    async fn update_project(&self, params: &ProjectsUpdateParams) -> Result<Project, TuiError>;

    async fn list_dirs(&self, params: &FsListDirsParams) -> Result<FsListDirsResult, TuiError>;

    async fn create_dir(&self, params: &FsCreateDirParams) -> Result<FsCreateDirResult, TuiError>;

    async fn read_memory_page(&self, params: &MemoryReadParams) -> Result<MemoryPage, TuiError>;

    async fn write_memory_page(
        &self,
        params: &MemoryWriteParams,
    ) -> Result<MemoryWriteResult, TuiError>;

    async fn delete_memory_page(
        &self,
        params: &MemoryDeleteParams,
    ) -> Result<MemoryChange, TuiError>;

    async fn search_memory(
        &self,
        params: &MemorySearchParams,
    ) -> Result<Vec<MemorySearchHit>, TuiError>;

    async fn load_memory_changes(
        &self,
        params: &MemoryChangesParams,
    ) -> Result<MemoryChangesResult, TuiError>;

    async fn load_memory_diff(&self, params: &MemoryChangeDiffParams) -> Result<String, TuiError>;

    async fn undo_memory_change(&self, params: &MemoryUndoParams)
    -> Result<MemoryChange, TuiError>;

    async fn approve_memory_proposal(
        &self,
        params: &MemoryApproveParams,
    ) -> Result<MemoryChange, TuiError>;

    async fn reject_memory_proposal(&self, params: &MemoryRejectParams) -> Result<(), TuiError>;

    async fn load_harnesses(&self, api_level: u32) -> Result<Option<Vec<HarnessInfo>>, TuiError>;

    /// `harness.models` (API level 32). `None` below that level or on error.
    async fn load_harness_models(
        &self,
        api_level: u32,
        harness: Option<AdapterKind>,
        refresh: bool,
    ) -> Result<Option<Vec<HarnessModels>>, TuiError>;

    /// `openrouter.models` (API level 32). `None` below that level or on error.
    async fn load_openrouter_models(
        &self,
        api_level: u32,
        refresh: bool,
    ) -> Result<Option<OpenRouterModelsResult>, TuiError>;

    /// `update.status` (API level 8). `None` below it, and when the call fails: Home says
    /// nothing about updates then, and Settings asks again when it opens.
    async fn load_update_status(
        &self,
        api_level: u32,
    ) -> Result<Option<zerohead_core::update::UpdateStatus>, TuiError>;

    async fn subscribe_company(&self, company_id: &CompanyId) -> Result<(), TuiError>;

    async fn unsubscribe_company(&self, company_id: &CompanyId) -> Result<(), TuiError>;

    async fn load_run_log(
        &self,
        company_id: &CompanyId,
        run_id: &RunId,
    ) -> Result<Vec<RunLogEntry>, TuiError>;

    /// Loads everything the shell and read-only Home screen display for one company.
    /// Read-only: never calls `runs.mark_seen` or any mutating method.
    async fn load_company_snapshot(
        &self,
        company_id: &CompanyId,
        api_level: u32,
        harnesses: Option<&[HarnessInfo]>,
    ) -> Result<CompanyData, TuiError>;
}

impl TuiCalls for RpcClient {
    fn can_change_settings(&self) -> bool {
        crate::computers::can_change_settings(self.is_remote(), self.api_level())
    }

    async fn load_companies(&self) -> Result<Vec<Company>, TuiError> {
        let result: CompaniesListResult = self.call("companies.list", &Empty {}).await?;
        Ok(result.companies)
    }

    async fn create_company(&self, params: &CompaniesCreateParams) -> Result<Company, TuiError> {
        let result: CompanyResult = self.call("companies.create", params).await?;
        Ok(result.company)
    }

    async fn load_templates(&self, api_level: u32) -> Result<Vec<TemplateSummary>, TuiError> {
        if api_level < crate::actions::TEMPLATES_API_LEVEL {
            return Ok(Vec::new());
        }
        let result: TemplatesListResult = self.call("templates.list", &Empty {}).await?;
        Ok(result.templates)
    }

    async fn import_company(
        &self,
        params: &CompaniesImportParams,
    ) -> Result<ImportResult, TuiError> {
        self.call("companies.import", params).await
    }

    async fn export_company(
        &self,
        params: &CompaniesExportParams,
    ) -> Result<CompaniesExportResult, TuiError> {
        self.call("companies.export", params).await
    }

    async fn decide_approval(&self, params: &ApprovalsDecideParams) -> Result<Approval, TuiError> {
        let result: ApprovalResult = self.call("approvals.decide", params).await?;
        Ok(result.approval)
    }

    async fn acknowledge_spend_fault(
        &self,
        params: &BudgetsAcknowledgeFaultParams,
    ) -> Result<(), TuiError> {
        let _: Empty = self.call("budgets.acknowledge_fault", params).await?;
        Ok(())
    }

    async fn set_budget(&self, params: &BudgetsSetParams) -> Result<Budget, TuiError> {
        let result: BudgetResult = self.call("budgets.set", params).await?;
        Ok(result.budget)
    }

    async fn create_task(&self, params: &TasksCreateParams) -> Result<Task, TuiError> {
        let result: TaskResult = self.call("tasks.create", params).await?;
        Ok(result.task)
    }

    async fn update_task(&self, params: &TasksUpdateParams) -> Result<Task, TuiError> {
        let result: TaskResult = self.call("tasks.update", params).await?;
        Ok(result.task)
    }

    async fn comment_task(&self, params: &TasksCommentParams) -> Result<TaskComment, TuiError> {
        let result: CommentResult = self.call("tasks.comment", params).await?;
        Ok(result.comment)
    }

    async fn worktree_diff(
        &self,
        params: &zerohead_core::TasksWorktreeDiffParams,
    ) -> Result<Option<zerohead_core::WorktreeDiff>, TuiError> {
        let result: zerohead_core::TasksWorktreeDiffResult =
            self.call("tasks.worktree_diff", params).await?;
        Ok(result.diff)
    }

    async fn worktree_merge(
        &self,
        params: &zerohead_core::TasksWorktreeMergeParams,
    ) -> Result<zerohead_core::WorktreeMergeResult, TuiError> {
        self.call("tasks.worktree_merge", params).await
    }

    async fn worktree_discard(
        &self,
        params: &zerohead_core::TasksWorktreeDiscardParams,
    ) -> Result<zerohead_core::TasksWorktreeDiscardResult, TuiError> {
        self.call("tasks.worktree_discard", params).await
    }

    async fn load_comments(
        &self,
        params: &TasksCommentsParams,
    ) -> Result<Vec<TaskComment>, TuiError> {
        let result: TasksCommentsResult = self.call("tasks.comments", params).await?;
        Ok(result.comments)
    }

    async fn load_attachments(
        &self,
        params: &zerohead_core::AttachmentsListParams,
    ) -> Result<Vec<zerohead_core::Attachment>, TuiError> {
        let result: zerohead_core::AttachmentsListResult =
            self.call("attachments.list", params).await?;
        Ok(result.attachments)
    }

    async fn mark_seen(&self, params: &RunsMarkSeenParams) -> Result<Run, TuiError> {
        let result: RunResult = self.call("runs.mark_seen", params).await?;
        Ok(result.run)
    }

    async fn cancel_run(&self, params: &RunsCancelParams) -> Result<(), TuiError> {
        let _: Empty = self.call("runs.cancel", params).await?;
        Ok(())
    }

    async fn load_approvals(
        &self,
        params: &ApprovalsListParams,
    ) -> Result<Vec<Approval>, TuiError> {
        let result: ApprovalsListResult = self.call("approvals.list", params).await?;
        Ok(result.approvals)
    }

    async fn load_approval(
        &self,
        params: &zerohead_core::governance::ApprovalsGetParams,
    ) -> Result<Approval, TuiError> {
        let result: zerohead_core::governance::ApprovalResult =
            self.call("approvals.get", params).await?;
        Ok(result.approval)
    }

    async fn run_now(&self, params: &AgentsRunNowParams) -> Result<(), TuiError> {
        let _: Empty = self.call("agents.run_now", params).await?;
        Ok(())
    }

    async fn create_agent(&self, params: &AgentsCreateParams) -> Result<Agent, TuiError> {
        let result: AgentResult = self.call("agents.create", params).await?;
        Ok(result.agent)
    }

    async fn update_agent(&self, params: &AgentsUpdateParams) -> Result<Agent, TuiError> {
        let result: AgentResult = self.call("agents.update", params).await?;
        Ok(result.agent)
    }

    async fn agent_lifecycle(
        &self,
        action: crate::team::Lifecycle,
        params: &zerohead_core::rpc::AgentsGetParams,
    ) -> Result<Option<Agent>, TuiError> {
        if action == crate::team::Lifecycle::Delete {
            let _: Empty = self.call(action.method(), params).await?;
            return Ok(None);
        }
        let result: AgentResult = self.call(action.method(), params).await?;
        Ok(Some(result.agent))
    }

    async fn create_project(&self, params: &ProjectsCreateParams) -> Result<Project, TuiError> {
        let result: ProjectResult = self.call("projects.create", params).await?;
        Ok(result.project)
    }

    async fn update_project(&self, params: &ProjectsUpdateParams) -> Result<Project, TuiError> {
        let result: ProjectResult = self.call("projects.update", params).await?;
        Ok(result.project)
    }

    async fn list_dirs(&self, params: &FsListDirsParams) -> Result<FsListDirsResult, TuiError> {
        self.call("fs.list_dirs", params).await
    }

    async fn create_dir(&self, params: &FsCreateDirParams) -> Result<FsCreateDirResult, TuiError> {
        self.call("fs.create_dir", params).await
    }

    async fn read_memory_page(&self, params: &MemoryReadParams) -> Result<MemoryPage, TuiError> {
        let result: MemoryPageResult = self.call("memory.read", params).await?;
        Ok(result.page)
    }

    async fn write_memory_page(
        &self,
        params: &MemoryWriteParams,
    ) -> Result<MemoryWriteResult, TuiError> {
        self.call("memory.write", params).await
    }

    async fn delete_memory_page(
        &self,
        params: &MemoryDeleteParams,
    ) -> Result<MemoryChange, TuiError> {
        let result: MemoryChangeResult = self.call("memory.delete", params).await?;
        Ok(result.change)
    }

    async fn search_memory(
        &self,
        params: &MemorySearchParams,
    ) -> Result<Vec<MemorySearchHit>, TuiError> {
        let result: MemorySearchResult = self.call("memory.search", params).await?;
        Ok(result.hits)
    }

    async fn load_memory_changes(
        &self,
        params: &MemoryChangesParams,
    ) -> Result<MemoryChangesResult, TuiError> {
        self.call("memory.changes", params).await
    }

    async fn load_memory_diff(&self, params: &MemoryChangeDiffParams) -> Result<String, TuiError> {
        let result: MemoryChangeDiffResult = self.call("memory.change_diff", params).await?;
        Ok(result.diff)
    }

    async fn undo_memory_change(
        &self,
        params: &MemoryUndoParams,
    ) -> Result<MemoryChange, TuiError> {
        let result: MemoryChangeResult = self.call("memory.undo", params).await?;
        Ok(result.change)
    }

    async fn approve_memory_proposal(
        &self,
        params: &MemoryApproveParams,
    ) -> Result<MemoryChange, TuiError> {
        let result: MemoryChangeResult = self.call("memory.approve", params).await?;
        Ok(result.change)
    }

    async fn reject_memory_proposal(&self, params: &MemoryRejectParams) -> Result<(), TuiError> {
        let _: Empty = self.call("memory.reject", params).await?;
        Ok(())
    }

    async fn load_harnesses(&self, api_level: u32) -> Result<Option<Vec<HarnessInfo>>, TuiError> {
        if api_level < HARNESS_API_LEVEL {
            return Ok(None);
        }
        match self
            .call::<Empty, HarnessesResult>("harness.list", &Empty {})
            .await
        {
            Ok(result) => Ok(Some(result.harnesses)),
            Err(_) => Ok(None),
        }
    }

    async fn load_harness_models(
        &self,
        api_level: u32,
        harness: Option<AdapterKind>,
        refresh: bool,
    ) -> Result<Option<Vec<HarnessModels>>, TuiError> {
        if api_level < crate::models::MODEL_CATALOG_API_LEVEL {
            return Ok(None);
        }
        match self
            .call::<HarnessModelsParams, HarnessModelsResult>(
                "harness.models",
                &HarnessModelsParams {
                    harness,
                    refresh: refresh.then_some(true),
                },
            )
            .await
        {
            Ok(result) => Ok(Some(result.catalogs)),
            Err(_) => Ok(None),
        }
    }

    async fn load_openrouter_models(
        &self,
        api_level: u32,
        refresh: bool,
    ) -> Result<Option<OpenRouterModelsResult>, TuiError> {
        if api_level < crate::models::MODEL_CATALOG_API_LEVEL {
            return Ok(None);
        }
        Ok(self
            .call::<OpenRouterModelsParams, OpenRouterModelsResult>(
                "openrouter.models",
                &OpenRouterModelsParams {
                    refresh: refresh.then_some(true),
                },
            )
            .await
            .ok())
    }

    async fn load_update_status(
        &self,
        api_level: u32,
    ) -> Result<Option<zerohead_core::update::UpdateStatus>, TuiError> {
        if api_level < crate::updates::UPDATE_API_LEVEL {
            return Ok(None);
        }
        Ok(self.call("update.status", &Empty {}).await.ok())
    }

    async fn subscribe_company(&self, company_id: &CompanyId) -> Result<(), TuiError> {
        let _: Empty = self
            .call(
                "events.subscribe",
                &EventsSubscribeParams {
                    company_id: company_id.clone(),
                },
            )
            .await?;
        Ok(())
    }

    async fn unsubscribe_company(&self, company_id: &CompanyId) -> Result<(), TuiError> {
        let _: Empty = self
            .call(
                "events.unsubscribe",
                &EventsUnsubscribeParams {
                    company_id: company_id.clone(),
                },
            )
            .await?;
        Ok(())
    }

    async fn load_run_log(
        &self,
        company_id: &CompanyId,
        run_id: &RunId,
    ) -> Result<Vec<RunLogEntry>, TuiError> {
        let result: RunsLogResult = self
            .call(
                "runs.log",
                &RunsLogParams {
                    company_id: company_id.clone(),
                    run_id: run_id.clone(),
                    after_seq: None,
                },
            )
            .await?;
        Ok(result.entries)
    }

    async fn load_company_snapshot(
        &self,
        company_id: &CompanyId,
        api_level: u32,
        harnesses: Option<&[HarnessInfo]>,
    ) -> Result<CompanyData, TuiError> {
        let mut data = CompanyData {
            loaded: true,
            ..CompanyData::default()
        };

        let agents_params = AgentsListParams {
            company_id: company_id.clone(),
            archived: None,
            deleted: None,
        };
        let approvals_params = ApprovalsListParams {
            company_id: company_id.clone(),
            status: Some(ApprovalStatus::Pending),
            limit: None,
        };
        let proposals_params = MemoryProposalsParams {
            company_id: company_id.clone(),
            agent_id: None,
        };
        let budgets_params = BudgetsListParams {
            company_id: company_id.clone(),
        };
        let runs_params = RunsListParams {
            company_id: company_id.clone(),
            agent_id: None,
            task_id: None,
            unseen_failed: None,
            limit: Some(100),
        };
        let tasks_params = TasksListParams {
            company_id: company_id.clone(),
            status: None,
            assignee_agent_id: None,
            project_id: None,
            routine_id: None,
            kind: None,
            include_chat: None,
        };
        let projects_params = ProjectsListParams {
            company_id: company_id.clone(),
        };
        let pages_params = MemoryListParams {
            company_id: company_id.clone(),
            folder: None,
            agent_id: None,
        };
        let costs_params = CostsSummaryParams {
            company_id: company_id.clone(),
            from: None,
            to: None,
            group_by: CostGroup::Agent,
        };

        let (agents, approvals, proposals, budgets, runs, tasks, projects, pages, costs) = tokio::join!(
            self.call::<_, AgentsListResult>("agents.list", &agents_params),
            self.call::<_, ApprovalsListResult>("approvals.list", &approvals_params),
            self.call::<_, MemoryProposalsResult>("memory.proposals", &proposals_params),
            self.call::<_, BudgetsListResult>("budgets.list", &budgets_params),
            self.call::<_, RunsListResult>("runs.list", &runs_params),
            self.call::<_, TasksListResult>("tasks.list", &tasks_params),
            self.call::<_, ProjectsListResult>("projects.list", &projects_params),
            self.call::<_, MemoryListResult>("memory.list", &pages_params),
            self.call::<_, CostsSummaryResult>("costs.summary", &costs_params),
        );

        match agents {
            Ok(res) => data.agents = res.agents,
            Err(_) => data.partial_error = true,
        }
        match approvals {
            Ok(res) => data.approvals = res.approvals,
            Err(_) => data.partial_error = true,
        }
        match proposals {
            Ok(res) => data.proposals = res.proposals,
            Err(_) => data.partial_error = true,
        }
        match budgets {
            Ok(res) => data.budgets = res,
            Err(_) => data.partial_error = true,
        }
        match runs {
            Ok(res) => data.runs = res.runs,
            Err(_) => data.partial_error = true,
        }
        match tasks {
            Ok(res) => data.tasks = res.tasks,
            Err(_) => data.partial_error = true,
        }
        match projects {
            Ok(res) => {
                data.projects = res.projects;
                data.projects_known = true;
            }
            Err(_) => data.partial_error = true,
        }
        match pages {
            Ok(res) => data.memory_pages = res.pages,
            Err(_) => data.partial_error = true,
        }
        match costs {
            Ok(res) => data.costs = Some(res.rows),
            Err(_) => data.partial_error = true,
        }

        if api_level >= SEEN_MARK_API_LEVEL {
            match self
                .call::<_, RunsListResult>(
                    "runs.list",
                    &RunsListParams {
                        company_id: company_id.clone(),
                        agent_id: None,
                        task_id: None,
                        unseen_failed: Some(true),
                        limit: Some(500),
                    },
                )
                .await
            {
                Ok(res) => data.unseen_failed = res.runs,
                Err(_) => data.partial_error = true,
            }
        }

        if api_level >= TASK_COSTS_API_LEVEL {
            match self
                .call::<_, CostsByTaskResult>(
                    "costs.by_task",
                    &CostsByTaskParams {
                        company_id: company_id.clone(),
                    },
                )
                .await
            {
                Ok(res) => data.task_costs = Some(res.rows),
                Err(_) => data.partial_error = true,
            }
        }

        if api_level >= HARNESS_API_LEVEL
            && !unconnected_tools(&data.agents, harnesses).is_empty()
            && let Ok(res) = self
                .call::<_, HarnessWaitingResult>(
                    "harness.waiting",
                    &HarnessWaitingParams {
                        company_id: company_id.clone(),
                    },
                )
                .await
        {
            data.harness_waiting = res.agents;
        }

        // OpenRouter (API level 13): whether the key is set, and the runs that wait for it, only
        // while it is not and an active agent here needs it. A failure leaves Home quiet about it.
        if api_level >= crate::openrouter::OPENROUTER_API_LEVEL
            && let Ok(status) = self
                .call::<_, OpenRouterStatus>("openrouter.status", &Empty {})
                .await
        {
            data.openrouter_key_set = Some(status.key.set);
            let needs_it = data.agents.iter().any(|a| {
                a.status == AgentStatus::Active
                    && crate::openrouter::needs_install_key(a.adapter, &a.adapter_config)
            });
            if !status.key.set
                && needs_it
                && let Ok(res) = self
                    .call::<_, OpenRouterWaitingResult>(
                        "openrouter.waiting",
                        &OpenRouterWaitingParams {
                            company_id: company_id.clone(),
                        },
                    )
                    .await
            {
                data.openrouter_waiting = res.agents;
            }
        }

        // Teams (plan/22), only on a computer that has them. A failure leaves the tree without them.
        if api_level >= crate::teams::TEAMS_API_LEVEL
            && let Ok(res) = self
                .call::<_, zerohead_core::TeamsListResult>(
                    "teams.list",
                    &zerohead_core::TeamsListParams {
                        company_id: company_id.clone(),
                    },
                )
                .await
        {
            data.teams = res.teams;
        }

        // The archive, only on a computer that has one. A failure leaves it empty.
        if api_level >= crate::team::ARCHIVE_API_LEVEL
            && let Ok(res) = self
                .call::<_, AgentsListResult>(
                    "agents.list",
                    &AgentsListParams {
                        company_id: company_id.clone(),
                        archived: Some(true),
                        deleted: None,
                    },
                )
                .await
        {
            data.archived_agents = res.agents;
        }
        if api_level >= crate::team::ARCHIVE_API_LEVEL
            && let Ok(res) = self
                .call::<_, AgentsListResult>(
                    "agents.list",
                    &AgentsListParams {
                        company_id: company_id.clone(),
                        archived: None,
                        deleted: Some(true),
                    },
                )
                .await
        {
            data.deleted_agents = res.agents.into_iter().map(state::as_deleted).collect();
        }

        // Names, and Home's expired Composio accounts. A failure is not an incomplete company
        // and does not wake anything.
        if let Ok(res) = self
            .call::<_, ConnectorsListResult>(
                "connectors.list",
                &ConnectorsListParams {
                    company_id: company_id.clone(),
                },
            )
            .await
        {
            data.connectors = res.connectors;
        }
        // Home's triggers held at their cap (API level 12). A failure leaves Home quiet about it.
        if api_level >= crate::composio::TRIGGERS_API_LEVEL
            && let Ok(res) = self
                .call::<_, zerohead_core::triggers::TriggersListResult>(
                    "triggers.list",
                    &zerohead_core::triggers::TriggersListParams {
                        company_id: company_id.clone(),
                        connector_id: None,
                    },
                )
                .await
        {
            data.triggers = res.triggers;
        }

        // Whether agents may change their own instructions, for the agent's page (API level 18).
        if api_level >= crate::team::OWN_INSTRUCTIONS_API_LEVEL
            && let Ok(res) = self
                .call::<_, zerohead_core::rpc::CompanySettingsResult>(
                    "companies.settings",
                    &zerohead_core::rpc::CompanySettingsParams {
                        company_id: company_id.clone(),
                    },
                )
                .await
        {
            data.own_instructions_company = Some(res.settings.agents_edit_own_instructions);
            if api_level >= crate::team::ALL_CONNECTORS_API_LEVEL {
                data.use_all_connectors_company = Some(res.settings.agents_use_all_connectors);
            }
            if api_level >= crate::connectors::CONNECTOR_TOOL_CONTROLS_API_LEVEL {
                data.granular_connector_access_company =
                    Some(res.settings.granular_connector_access);
            }
            if api_level >= crate::composio::COMPOSIO_DIRECT_API_LEVEL {
                data.outside_calls_need_approval_company =
                    Some(res.settings.outside_calls_need_approval);
            }
            if api_level >= crate::team::SUBAGENT_CONTROL_API_LEVEL {
                data.full_subagent_control_company =
                    Some(res.settings.agents_full_subagent_control);
            }
            if api_level >= crate::fallback::FALLBACK_MODELS_API_LEVEL {
                data.default_fallback_chain = res.settings.default_fallback_chain;
            }
        }

        // Active managed browser session for the company (API level 62).
        if api_level >= zerohead_core::MANAGED_BROWSER_API_LEVEL
            && let Ok(res) = self
                .call::<_, zerohead_core::BrowserSessionsResult>(
                    "browser.sessions",
                    &zerohead_core::BrowserSessionsParams {
                        company_id: Some(company_id.clone()),
                    },
                )
                .await
        {
            data.browser_session = res.sessions.into_iter().find(|s| {
                s.company_id == *company_id
                    && (s.active
                        || s.watcher_count > 0
                        || s.takeover_state != zerohead_core::BrowserTakeoverState::None)
            });
        }

        // Linked external tracker tickets for eligible work tasks in batches <= 1,000 (API level 67).
        if api_level >= crate::trackers::TRACKERS_API_LEVEL {
            let work_ids: Vec<&zerohead_core::TaskId> = data
                .tasks
                .iter()
                .filter(|t| t.kind == zerohead_core::TaskKind::Work)
                .map(|t| &t.id)
                .collect();
            for chunk in work_ids.chunks(1000) {
                if let Ok(res) = self
                    .call::<_, zerohead_core::TrackerLinksResult>(
                        "trackers.links_list",
                        &serde_json::json!({
                            "company_id": company_id,
                            "task_ids": chunk,
                        }),
                    )
                    .await
                {
                    data.tracker_links.extend(res.links);
                }
            }
        }

        // Load logs for currently running runs so Home can show each run's latest step.
        let running_ids: Vec<RunId> = data
            .runs
            .iter()
            .filter(|r| r.status == RunStatus::Running)
            .map(|r| r.id.clone())
            .collect();
        for run_id in running_ids {
            if let Ok(entries) = self.load_run_log(company_id, &run_id).await {
                let log = data.run_logs.entry(run_id).or_default();
                state::merge_run_log(log, entries);
            }
        }

        Ok(data)
    }
}
