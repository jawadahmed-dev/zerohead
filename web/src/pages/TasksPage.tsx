import { useEffect, useMemo, useState } from "react";
import { Columns3, List, Plus, SlidersHorizontal } from "lucide-react";
import { Link, useSearchParams } from "react-router";
import { useCreateTask, useTaskTeams, useTeams } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasSlashDispatch, hasAgentProjects, hasPersonalTodos, hasRoutines } from "../api/serverInfo";
import type { Task, TaskPriority, TaskStatus, Team } from "../api/types";
import { AgentFace } from "../components/AgentFace";
import { TasksBoard, useTaskMoves } from "../components/task/TasksBoard";
import { WeekView } from "../components/task/WeekView";
import { taskPresentation, TaskRow, useTaskRowFacts } from "../components/TaskRow";
import { TaskCreateSheet } from "../components/TaskCreateForm";
import { TaskDockComposer } from "../components/TaskDockComposer";
import { ErrorState, OfflineState } from "../components/ui";
import { formatErrorMessage } from "../lib/errors";
import { agentsByTeam, teamPath } from "../lib/teams";
import {
  TASK_PRIORITY_LABELS,
  TASK_PRIORITY_ORDER,
  TASK_STATUS_LABELS,
  TASK_STATUS_ORDER,
} from "../lib/format";
import {
  NO_PROJECT,
  PERSONAL,
  TASK_FILTERS,
  UNASSIGNED,
  applyExtraFilters,
  filterTasks,
  groupByState,
  groupTasks,
  keepTaskGrouping,
  readTaskGrouping,
  parseTaskFilter,
  sortTasks,
  type ExtraFilters,
  type TaskFilter,
  type TaskGroup,
  type TaskGrouping,
} from "../lib/tasks";

const EMPTY_WORDS: Record<TaskFilter, string> = {
  open: "Nothing is open.",
  personal: "No open personal todos.",
  waiting: "Nothing waits on you.",
  finished: "Nothing has finished yet.",
  all: "There are no tasks.",
};

type TaskHierarchyFilter = "all" | "top" | "subtasks";
const NUMBER_LOOKUP = /^#(\d+)$/;

/** Tasks (plan/56): what is open by what it needs, what is regular, and what is finished.
 * The list and board share the same filters, live facts and new task draft. */
export function TasksPage() {
  const { activeCompanyId: companyId, connection, reconnectNow } = useApi();
  const canAttachProjects = hasAgentProjects(connection.server);
  const [params, setParams] = useSearchParams();
  const week = params.get("view") === "week" && hasRoutines(connection.server);
  const board = params.get("view") === "board";
  const [addingRegular, setAddingRegular] = useState(false);
  useEffect(() => {
    // Leaving the week with Back closes its form too.
    if (!week) setAddingRegular(false);
  }, [week]);
  const canPersonal = hasPersonalTodos(connection.server);
  const requested = parseTaskFilter(params.get("show"));
  const filter = requested === "personal" && !canPersonal ? "open" : requested;
  const statusParam = params.get("status") ?? "";
  const extra: ExtraFilters = {
    status: (TASK_STATUS_ORDER as readonly string[]).includes(statusParam)
      ? (statusParam as TaskStatus)
      : "",
    agent: params.get("agent") ?? "",
    project: params.get("project") ?? "",
  };
  const hasExtra = Boolean(extra.status || extra.agent || extra.project);

  const facts = useTaskRowFacts(companyId);
  const { tasksQuery, projects, state, agentsById, waiting, runningIds } = facts;
  const createTask = useCreateTask();
  const [createSheet, setCreateSheet] = useState<{
    title: string;
    assigneeId: string;
    projectId: string | null | undefined;
  } | null>(null);
  const [createdTask, setCreatedTask] = useState<Task | null>(null);
  const [draft, setDraft] = useState("");
  const [grouping, setGrouping] = useState<TaskGrouping>(readTaskGrouping);
  // Open at once when the address needs it, so a list that is come back to keeps its place.
  const [moreFiltersOpen, setMoreFiltersOpen] = useState(hasExtra || filter === "waiting" || filter === "all");
  const [titleFilter, setTitleFilter] = useState("");
  const [priorityFilter, setPriorityFilter] = useState<TaskPriority | "">("");
  const [hierarchyFilter, setHierarchyFilter] = useState<TaskHierarchyFilter>("all");
  const chooseGrouping = (value: TaskGrouping) => {
    setGrouping(value);
    keepTaskGrouping(value);
  };

  useEffect(() => {
    setMoreFiltersOpen(false);
    setTitleFilter("");
    setPriorityFilter("");
    setHierarchyFilter("all");
  }, [companyId]);

  const allTasks = tasksQuery.data;

  const titleNeedle = titleFilter.trim().toLowerCase();
  const numberLookup = titleNeedle.match(NUMBER_LOOKUP);
  const searchedNumber = numberLookup ? Number(numberLookup[1]) : null;
  const hasLocal = Boolean(titleNeedle || priorityFilter || hierarchyFilter !== "all");
  const narrowed = useMemo(() => {
    if (!allTasks) return [];
    const scoped = applyExtraFilters(allTasks, extra);
    return scoped.filter((task) => {
      if (priorityFilter && task.priority !== priorityFilter) return false;
      if (hierarchyFilter === "top" && task.parent_task_id !== null) return false;
      if (hierarchyFilter === "subtasks" && task.parent_task_id === null) return false;
      if (!titleNeedle) return true;
      if (searchedNumber !== null) return task.number === searchedNumber;
      return task.title.toLowerCase().includes(titleNeedle);
    });
  }, [
    allTasks,
    extra.status,
    extra.agent,
    extra.project,
    priorityFilter,
    hierarchyFilter,
    titleNeedle,
    searchedNumber,
  ]);
  const waitingCount = narrowed.filter((t) => waiting.has(t.id)).length;
  const shown = useMemo(
    () => sortTasks(filterTasks(narrowed, filter, waiting), waiting, runningIds),
    [narrowed, filter, waiting, runningIds],
  );
  const moves = useTaskMoves(companyId, facts, shown, filter, extra);
  // By what it needs: what waits on the owner, what goes on, what failed, and the rest.
  // By agent: what waits on the owner, then each agent's in the Team order, then nobody's.
  // All together: one list with no heading, what waits still first, each row naming its agent.
  // With teams (plan/22): agents in no team first, then each team's agents under its name.
  const teams = useTeams(companyId).data;
  const taskTeams = useTaskTeams(companyId);
  const groups = useMemo<TaskGroup[] | null>(() => {
    if (board || grouping === "flat") return null;
    if (grouping === "state") {
      return filter === "finished"
        ? null
        : groupByState(shown, (task) => taskPresentation(task, facts).stateOf);
    }
    const sections = agentsByTeam(state.agents, teams ?? []);
    const order = sections.flatMap((section) => section.agents.map((a) => a.id));
    const teamOf =
      teams && teams.length > 0
        ? new Map(
            sections.flatMap((section) =>
              section.team ? section.agents.map((a) => [a.id, section.team] as [string, Team]) : [],
            ),
          )
        : undefined;
    return groupTasks(shown, waiting, order, Boolean(extra.agent), teamOf);
  }, [board, grouping, shown, waiting, state.agents, teams, extra.agent, filter, facts]);

  const offline = allTasks === undefined && !tasksQuery.isError && connection.state !== "connected";
  const loading = allTasks === undefined && !tasksQuery.isError && !offline;

  const hasFilters = hasExtra || hasLocal;
  useEffect(() => {
    if (hasFilters) setMoreFiltersOpen(true);
  }, [hasFilters]);

  const elsewhere = filter === "waiting" || filter === "all";
  useEffect(() => {
    if (elsewhere) setMoreFiltersOpen(true);
  }, [elsewhere]);

  const sub = offline
    ? "Not connected to zerohead yet, so there is nothing to show."
    : loading
      ? "Loading your tasks."
      : allTasks?.length === 0
        ? canPersonal
          ? "No tasks yet. Add a personal todo or give a task to an agent."
          : "No tasks yet. Write one below and give it to an agent."
        : null;

  function search(change: (next: URLSearchParams) => void, replace = false) {
    const next = new URLSearchParams(params);
    change(next);
    setParams(next, { replace });
  }
  const filterSearch = (show: TaskFilter) => {
    const next = new URLSearchParams(params);
    if (week) next.delete("view");
    if (show === "open") next.delete("show");
    else next.set("show", show);
    return next.toString();
  };
  const setExtra = (key: "status" | "agent" | "project", value: string) =>
    search((next) => (value ? next.set(key, value) : next.delete(key)), true);

  function groupHeading(group: TaskGroup) {
    if (group.kind === "personal") return "My todos";
    if (group.kind === "waiting") {
      return (
        <>
          Needs you <span className="needs-disc" aria-hidden="true">{group.tasks.length}</span>
        </>
      );
    }
    if (group.kind === "working") return "Working now";
    if (group.kind === "failed") return "Couldn’t finish";
    if (group.kind === "next") return "Next";
    if (group.kind === "over") return "Finished";
    if (group.kind === "unassigned") return "Unassigned";
    if (group.kind !== "agent") return null;
    const agent = agentsById.get(group.agentId);
    // Known agents already say "Bo, deleted".
    const name = agent?.name ?? "An agent";
    return (
      <Link to={`/agents/${group.agentId}`} className="who">
        <AgentFace id={agent?.id} name={agent?.name ?? "?"} small />
        {name}
      </Link>
    );
  }

  if (!companyId) return null;

  const tab = (key: TaskFilter) => (
    <Link
      key={key}
      to={{ search: filterSearch(key) }}
      className="filter"
      aria-current={!week && filter === key ? "true" : undefined}
    >
      {TASK_FILTERS.find((one) => one.key === key)!.label}
      {key === "waiting" && allTasks ? (
        <span className="filter-count" data-you={waitingCount > 0 ? "true" : undefined}>{waitingCount}</span>
      ) : null}
    </Link>
  );

  const emptyNotice = allTasks && allTasks.length > 0 && shown.length === 0 ? (
    <p className="home-note" role="status">
      {hasFilters && narrowed.length === 0 ? "No task matches these filters." : EMPTY_WORDS[filter]}
    </p>
  ) : null;

  return (
    <div className="home tasks-page" data-board={board || undefined}>
      <div className="home-body">
        <div className="col">
          <div className="tasks-top">
            <h1 className="say">Tasks</h1>
            <nav className="filters" aria-label="Show tasks">
              {tab("open")}
              {hasRoutines(connection.server) ? (
                <Link to={{ search: "view=week" }} className="filter" aria-current={week ? "true" : undefined}>Every week</Link>
              ) : null}
              {canPersonal ? tab("personal") : null}
              {tab("finished")}
            </nav>
            {week ? (
              <button type="button" className="btn" onClick={() => setAddingRegular(true)}>
                <Plus className="icon" aria-hidden="true" />
                Add something regular
              </button>
            ) : (
              <>
              <button
                type="button"
                className="filter"
                aria-expanded={moreFiltersOpen}
                aria-controls="more-task-filters"
                onClick={() => setMoreFiltersOpen((open) => !open)}
              >
                <SlidersHorizontal className="icon" aria-hidden="true" />
                <span className="more-filters-word">More filters{hasFilters ? " (on)" : ""}</span>
              </button>
              <div role="group" aria-label="Task view" className="task-views">
                <button
                  type="button"
                  className="filter"
                  aria-pressed={!board}
                  aria-label="List"
                  title="List"
                  onClick={() => {
                    if (board) search((next) => next.delete("view"));
                  }}
                >
                  <List aria-hidden="true" />
                </button>
                <button
                  type="button"
                  className="filter"
                  aria-pressed={board}
                  aria-label="Board"
                  title="Board"
                  onClick={() => {
                    if (!board) search((next) => next.set("view", "board"));
                  }}
                >
                  <Columns3 aria-hidden="true" />
                </button>
              </div>
              </>
            )}
          </div>
          {!week && sub ? <p className="sub">{sub}</p> : null}

          {week ? <WeekView companyId={companyId} creating={addingRegular} onCreating={setAddingRegular} /> : <>
          <div className="more-filters" id="more-task-filters" hidden={!moreFiltersOpen}>
            <div className="grouping">
              <nav aria-label="Show other tasks" className="grouping-part">
                {tab("waiting")}
                {tab("all")}
              </nav>
              {!board ? (
                <div className="grouping-part" role="group" aria-label="Show the list">
                  {(
                    [
                      ["state", "By what it needs"],
                      ["agent", "By agent"],
                      ["flat", "All together"],
                    ] as const
                  ).map(([value, label]) => (
                    <button
                      key={value}
                      type="button"
                      className="filter"
                      aria-pressed={grouping === value}
                      onClick={() => chooseGrouping(value)}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              ) : null}
            </div>
            <div className="more-filters-body">
              <label>
                <span>Title or #number</span>
                <input
                  className="inbox-filter-input"
                  aria-label="Filter by title or number"
                  type="search"
                  value={titleFilter}
                  onChange={(e) => setTitleFilter(e.target.value)}
                  placeholder="Title or #42"
                />
              </label>
              <label>
                <span>Status</span>
                <select
                  aria-label="Filter by status"
                  value={extra.status}
                  onChange={(e) => setExtra("status", e.target.value)}
                >
                  <option value="">Any status</option>
                  {TASK_STATUS_ORDER.map((s) => (
                    <option key={s} value={s}>
                      {TASK_STATUS_LABELS[s]}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                <span>Priority</span>
                <select
                  aria-label="Filter by priority"
                  value={priorityFilter}
                  onChange={(e) => setPriorityFilter(e.target.value as TaskPriority | "")}
                >
                  <option value="">Any priority</option>
                  {TASK_PRIORITY_ORDER.map((priority) => (
                    <option key={priority} value={priority}>
                      {TASK_PRIORITY_LABELS[priority]}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                <span>Owner</span>
                <select
                  aria-label="Filter by assignee"
                  value={extra.agent}
                  onChange={(e) => setExtra("agent", e.target.value)}
                >
                  <option value="">Any owner</option>
                  {canPersonal && <option value={PERSONAL}>Personal (Me)</option>}
                  <option value={UNASSIGNED}>Nobody yet</option>
                  {state.agents.map((agent) => (
                    <option key={agent.id} value={agent.id}>
                      {agent.name}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                <span>Project</span>
                <select
                  aria-label="Filter by project"
                  value={extra.project}
                  onChange={(e) => setExtra("project", e.target.value)}
                >
                  <option value="">Any project</option>
                  <option value={NO_PROJECT}>No project</option>
                  {projects.map((project) => (
                    <option key={project.id} value={project.id}>
                      {project.name}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                <span>Hierarchy</span>
                <select
                  aria-label="Filter by hierarchy"
                  value={hierarchyFilter}
                  onChange={(e) => setHierarchyFilter(e.target.value as TaskHierarchyFilter)}
                >
                  <option value="all">All tasks</option>
                  <option value="top">Top-level only</option>
                  <option value="subtasks">Subtasks only</option>
                </select>
              </label>
              {hasFilters ? (
                <button
                  type="button"
                  className="btn btn-plain"
                  onClick={() => {
                    setTitleFilter("");
                    setPriorityFilter("");
                    setHierarchyFilter("all");
                    search((next) => {
                      next.delete("status");
                      next.delete("agent");
                      next.delete("project");
                    }, true);
                  }}
                >
                  Clear filters
                </button>
              ) : null}
            </div>
          </div>

          {moves.feedback}
          {offline ? (
            <OfflineState resource="tasks" onReconnect={reconnectNow} />
          ) : tasksQuery.isError ? (
            <ErrorState
              message={formatErrorMessage(tasksQuery.error, "Could not load tasks.")}
              onRetry={() => void tasksQuery.refetch()}
            />
          ) : loading || !allTasks ? null : board ? (
            <>
              {emptyNotice}
              <TasksBoard
                companyId={companyId}
                facts={facts}
                moves={moves}
                shown={shown}
                filter={filter}
                extra={extra}
              />
            </>
          ) : shown.length === 0 ? emptyNotice : groups === null ? (
            <ul className="task-list">
              {shown.map((task) => (
                <TaskRow moves={moves} key={task.id} task={task} facts={facts} />
              ))}
            </ul>
          ) : (
            teamBlocks(groups).map(({ team, groups: inBlock }) => {
              const sections = inBlock.map((group) => {
                const key = group.kind === "agent" ? group.agentId : group.kind;
                const Heading = team ? "h3" : "h2";
                return (
                  <section key={key} className="task-group" data-kind={group.kind} aria-labelledby={`tasks-${key}`}>
                    <Heading className="label" id={`tasks-${key}`}>
                      {groupHeading(group)}
                    </Heading>
                    <ul className="task-list">
                      {group.tasks.map((task) => (
                        <TaskRow moves={moves} key={task.id} task={task} facts={facts} showAgent={group.kind !== "agent" && group.kind !== "unassigned"} />
                      ))}
                    </ul>
                  </section>
                );
              });
              if (!team) return sections;
              return (
                <section
                  key={`team-${team.id}`}
                  className="task-team"
                  aria-labelledby={`tasks-team-${team.id}`}
                >
                  <h2 className="team-label" id={`tasks-team-${team.id}`}>
                    {teamPath(team, teams ?? [])}
                  </h2>
                  {sections}
                </section>
              );
            })
          )}
          </>}
        </div>
      </div>

      {week ? null : <TaskDockComposer
        companyId={companyId}
        slashEnabled={hasSlashDispatch(connection.server)}
        inlineTarget
        inputId="tasks-new-task"
        label="New task"
        placeholder="Add a task"
        draft={draft}
        onDraftChange={setDraft}
        agents={state.agents}
        teams={taskTeams}
        canPersonal={canPersonal}
        preferredAssignee={filter === "personal" ? PERSONAL : extra.agent && extra.agent !== UNASSIGNED ? extra.agent : undefined}
        canAttachProjects={canAttachProjects}
        projects={projects}
        createdTask={createdTask}
        isPending={createTask.isPending}
        onCreateTask={(params) => createTask.mutateAsync(params)}
        onOpenDetails={({ title, assigneeId, projectId }) => setCreateSheet({ title, assigneeId, projectId })}
      />}

      {createSheet !== null ? (
        <TaskCreateSheet
          title="New task"
          companyId={companyId}
          agents={state.agents}
          teams={taskTeams}
          projects={projects}
          tasks={allTasks ?? []}
          defaultTitle={createSheet.title}
          defaultAssigneeId={createSheet.assigneeId}
          defaultProjectId={createSheet.projectId}
          canAttachProjects={canAttachProjects}
          submitting={createTask.isPending}
          onSubmit={(params) => createTask.mutateAsync(params)}
          onCreated={(task) => {
            setDraft("");
            setCreateSheet(null);
            setCreatedTask(task);
          }}
          onCancel={() => setCreateSheet(null)}
        />
      ) : null}
    </div>
  );
}

/** The sections in runs of the same team, so each team's agents sit under its name. */
function teamBlocks(groups: TaskGroup[]): { team: Team | null; groups: TaskGroup[] }[] {
  const blocks: { team: Team | null; groups: TaskGroup[] }[] = [];
  for (const group of groups) {
    const team = group.kind === "agent" ? (group.team ?? null) : null;
    const last = blocks[blocks.length - 1];
    if (last && last.team?.id === team?.id) last.groups.push(group);
    else blocks.push({ team, groups: [group] });
  }
  return blocks;
}
