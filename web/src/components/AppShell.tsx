import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  BookOpen,
  Download,
  ListChecks,
  Loader2,
  MessagesSquare,
  Plus,
  RefreshCw,
  Settings,
  Sparkles,
  Sun,
  Users,
  WifiOff,
  X,
} from "lucide-react";
import { Link, Outlet, useLocation, useNavigate } from "react-router";
import { useBotChats } from "../api/botChats";
import { queryKeys } from "../api/events";
import {
  useInbox,
  useProjects,
  useStandaloneChats,
  useTasks,
  useTeams,
  useUpdateStatus,
} from "../api/hooks";
import { rememberUpdating, updatingSentence } from "../lib/updates";
import { useApi } from "../api/provider";
import { hasBotChats, hasInbox, hasPersonalSkills, hasRemotes, hasChatWriter } from "../api/serverInfo";
import type { Agent, Company } from "../api/types";
import { needsByAgent } from "../lib/agentsState";
import { pendingByAgent } from "../lib/governance";
import {
  dismissPwaUpdate,
  getPwaUpdateState,
  subscribePwaUpdate,
} from "../lib/pwa";
import { onDesktopNavigate } from "../lib/desktop";
import { listRouteForDetailPath } from "../lib/routes";
import { agentsByTeam, teamPath } from "../lib/teams";
import { useArrange } from "./team/useArrange";
import { useAgentRows } from "../lib/useAgentRows";
import { useAgentsState, useAgentsStateAttribute, useAgentsStateTab } from "../lib/useAgentsState";
import { useNow } from "../lib/useNow";
import { AddComputerSheet } from "./AddComputerSheet";
import { AgentFace, CastContext } from "./AgentFace";
import { canChat, newWith } from "../lib/botChats/links";
import { castOf } from "../lib/botChats/mood";
import { CompanySwitcher } from "./CompanySwitcher";
import { DragEdge, sizedProps, useKeptWidth, type SizedPart } from "./DragEdge";
import { ComputerSwitcher } from "./ComputerSwitcher";
import { WorkspaceBar } from "./WorkspaceBar";
import { MoreMenu } from "./MoreMenu";
import { SetupSheet, useSetupSteps } from "./SetupSteps";
import { desktopApp } from "../lib/desktop";
import { takeNewerApp } from "../lib/desktopUpdate";
import { UnsavedGuardProvider } from "./UnsavedGuard";
import { TelemetryNotice } from "./TelemetryNotice";
import { UpdateNotice } from "./UpdateNotice";
import { Button } from "./ui";
import { LibraryTabs } from "./LibraryTabs";
import { SubscriptionLeft } from "./SubscriptionLeft";
import { MonthlySpend } from "./MonthlySpend";
import { memoryScreenPath } from "../lib/memoryScope";
import { chatPath, isChatsPath } from "../lib/botChats/address";
import { useKeptScroll } from "./useKeptScroll";

const SIDEBAR: SizedPart = {
  key: "zerohead.sidebar_width", variable: "--side-width", label: "Width of the sidebar", min: 200, max: 440, rest: 380, side: "left",
};

/** The mark: two peaks holding a dot. The dot is water while any agent runs. */
export function Mark({ running }: { running: boolean }) {
  return (
    <svg className="mark" viewBox="0 0 24 24" aria-hidden="true" data-running={running ? "true" : undefined}>
      <path d="M2 19 8.5 7.5l3.5 6 3.5-7.5L22 19" />
      <circle className="life" cx="12" cy="7.2" r="1.7" />
    </svg>
  );
}

/** What is in the Library: the company's pages, its files and its skills. */
const isLibraryPath = (path: string) => /^\/(?:library|memory|media|skills)(?:\/|$)/.test(path);
/** A teammate, in its chat or on its own page. */
const isTeamPath = (path: string) => /^\/(?:chats|agents)(?:\/|$)/.test(path);

/** Memory's list and one page are drawn; its change feed, search, proposals and new-page form are not yet. */
function isDrawnMemory(path: string): boolean {
  return path === "/memory" || path === "/memory/" || path.startsWith("/memory/page/");
}

const needsWords = (n: number) => `${n} ${n === 1 ? "thing needs" : "things need"} you`;

/** The sun, for what needs the owner: a number for the eye, and words for a screen reader. */
function NeedsDisc({ count, testId }: { count: number; testId?: string }) {
  return (
    <>
      <span className="needs-disc" data-testid={testId} aria-hidden="true">
        {count > 99 ? "99+" : count}
      </span>
      <span className="sr-only">{` ${needsWords(count)}`}</span>
    </>
  );
}

export function AppShell({ companies }: { companies: Company[] }) {
  const {
    activeCompanyId,
    connection,
    localConnection,
    hosted,
    isRemote,
    selectComputer,
    reconnectNow,
  } = useApi();
  const [pwaUpdate, setPwaUpdate] = useState(() => getPwaUpdateState());
  // After an update of the computer the desktop app shows the new one by itself.
  const answers = localConnection.state === "connected";
  useEffect(() => (answers && desktopApp() ? takeNewerApp() : undefined), [answers]);
  const [sideWidth, setSideWidth] = useKeptWidth(SIDEBAR);
  const [setupOpen, setSetupOpen] = useState(false);
  const [addComputerOpen, setAddComputerOpen] = useState(false);
  const location = useLocation();
  const navigate = useNavigate();
  const workspacePaneRef = useRef<HTMLElement | null>(null);

  const queryClient = useQueryClient();
  const state = useAgentsState(activeCompanyId);
  const { result } = state;
  useAgentsStateAttribute(activeCompanyId ? (result?.state ?? null) : null);
  useAgentsStateTab(activeCompanyId ? result : null);

  const tasksQuery = useTasks(activeCompanyId);
  const agentsInvalidated = Boolean(
    activeCompanyId && queryClient.getQueryState(queryKeys.agents(activeCompanyId))?.isInvalidated,
  );
  const tasksInvalidated = Boolean(
    activeCompanyId && queryClient.getQueryState(queryKeys.tasks(activeCompanyId))?.isInvalidated,
  );
  // Projects are loaded here so the new-task form opens with them ready.
  useProjects(activeCompanyId);
  const setup = useSetupSteps(activeCompanyId);
  const now = useNow(true, 30_000);

  const tasks = tasksQuery.data;
  const pending = useMemo(() => pendingByAgent(state.approvals), [state.approvals]);
  const rows = useAgentRows(state.agents, result, pending, tasks, now, state.harnesses);
  const chatsOn = hasBotChats(connection.server) && companies.length > 0;
  const bots = useBotChats(activeCompanyId, chatsOn).data;
  // Agents grouped by team (plan/22): those in no team first, then each team with people.
  const teams = useTeams(activeCompanyId).data;
  const sections = useMemo(() => {
    const lineOf = new Map(rows.map((r) => [r.agent.id, r]));
    return agentsByTeam(rows.map((r) => r.agent), teams ?? []).map(({ team, agents }) => ({
      team,
      rows: agents.map((a) => lineOf.get(a.id)!),
    }));
  }, [rows, teams]);
  const arrange = useArrange(activeCompanyId, state.agents, teams ?? []);
  const needsCount = result?.needs.length ?? 0;
  const anyRunning = (result?.running.length ?? 0) > 0;
  const needsOf = useMemo(() => needsByAgent(result?.needs ?? []), [result]);

  useEffect(() => subscribePwaUpdate(setPwaUpdate), []);

  // A tapped notification asks the open app to go to its screen (see public/push-sw.js).
  useEffect(() => {
    const container = typeof navigator === "undefined" ? undefined : navigator.serviceWorker;
    if (!container?.addEventListener) return;
    const onMessage = (event: MessageEvent) => {
      const data = event.data as { type?: unknown; url?: unknown } | null;
      if (
        data?.type === "zerohead:navigate" &&
        typeof data.url === "string" &&
        /^\/(?!\/)/.test(data.url)
      ) {
        void navigate(data.url);
      }
    };
    container.addEventListener("message", onMessage);
    return () => container.removeEventListener?.("message", onMessage);
  }, [navigate]);
  useEffect(() => onDesktopNavigate((path) => void navigate(path)), [navigate]);

  const localDown =
    isRemote &&
    (localConnection.state === "reconnecting" ||
      localConnection.state === "disconnected" ||
      ((localConnection.state === "connecting" || localConnection.state === "authenticating") &&
        localConnection.reconnectAttempt > 0));

  const showConnectionBanner =
    localDown ||
    connection.state === "blocked" ||
    connection.state === "reconnecting" ||
    connection.state === "disconnected" ||
    connection.state === "connecting" ||
    connection.state === "authenticating";

  const isConnecting =
    !localDown &&
    (connection.state === "connecting" || connection.state === "authenticating");

  const clock = useNow(connection.retryAt !== null);
  const retryIn =
    connection.retryAt !== null && connection.state === "reconnecting"
      ? ` Next try in ${Math.max(0, Math.ceil((connection.retryAt - clock) / 1000))}s.`
      : "";
  const updateStatus = useUpdateStatus().data;
  const thisComputer = !hosted && !isRemote;
  useEffect(() => {
    if (thisComputer && updateStatus) rememberUpdating(updateStatus);
  }, [thisComputer, updateStatus]);
  const updating =
    thisComputer && connection.state !== "blocked" ? updatingSentence(Math.max(clock, Date.now())) : null;
  const bannerMessage = updating
    ? updating
    : localDown
    ? localConnection.state === "reconnecting" || localConnection.reconnectAttempt > 0
      ? `Cannot reach this computer's zerohead server. Reconnecting (attempt ${localConnection.reconnectAttempt})… Cached data may be out of date.`
      : "Cannot reach this computer's zerohead server. Cached data may be out of date."
    : connection.problem && connection.state !== "connecting"
      ? `${connection.problem.title}. ${connection.problem.message}${retryIn} Cached data may be out of date.`
      : connection.state === "reconnecting"
      ? `Connection lost. Reconnecting (attempt ${connection.reconnectAttempt})… Cached data may be out of date.`
      : connection.state === "connecting"
        ? "Reconnecting to zerohead… Cached data may be out of date."
        : connection.state === "authenticating"
          ? "Signing in to zerohead… Cached data may be out of date."
          : "Disconnected from the zerohead server. Cached data may be out of date.";

  // The screens drawn after the mockup (Home, Tasks, one task, Runs, one run) fill the working area themselves,
  // with their box docked at its bottom; the others still sit in a padded container.
  const isHome = location.pathname === "/";
  const isStandaloneChat =
    location.pathname === "/chat" || location.pathname.startsWith("/chat/");
  // Chats has its own list, menu and way back (`plan/51` §3): no sidebar and no bar at the bottom.
  const isChats = isChatsPath(location.pathname);
  // On a phone one conversation has the whole screen; its way back is its own.
  const inChat = /^\/chats\/./.test(location.pathname);
  const cast = useMemo(() => castOf(bots?.bots), [bots]);
  const isSettingsGridRoute =
    /^\/settings(?:\/(?:general|company|tools|notifications|devices))?\/?$/.test(location.pathname);
  const inboxOn = hasInbox(connection.server);
  const standaloneChatOn = hasChatWriter(connection.server);
  const hasCompanies = companies.length > 0;
  const inboxQuery = useInbox(activeCompanyId);
  const inboxUnread = inboxQuery.data?.unread_count ?? 0;
  const standaloneChatsQuery = useStandaloneChats(false, standaloneChatOn);
  const standaloneRunningCount = useMemo(
    () => (standaloneChatsQuery.data ?? []).filter((c) => c.is_running).length,
    [standaloneChatsQuery.data],
  );

  // Keep the PWA app badge in sync with unread Inbox items where the platform supports it (`plan/29` §6).
  useEffect(() => {
    if (!inboxOn || typeof navigator === "undefined") return;
    const nav = navigator as Navigator & {
      setAppBadge?: (count?: number) => Promise<void>;
      clearAppBadge?: () => Promise<void>;
    };
    if (inboxUnread > 0 && typeof nav.setAppBadge === "function") {
      void nav.setAppBadge(inboxUnread).catch(() => {});
    } else if (inboxUnread === 0 && typeof nav.clearAppBadge === "function") {
      void nav.clearAppBadge().catch(() => {});
    }
  }, [inboxOn, inboxUnread]);

  // An agent's own memory (`/agents/:id/memory/...`) is drawn like company memory's screens.
  const memoryScreen = memoryScreenPath(location.pathname);
  const drawn =
    isHome ||
    isStandaloneChat ||
    isChats ||
    location.pathname === "/library" ||
    location.pathname === "/media" ||
    location.pathname === "/graph" ||
    location.pathname === "/views" ||
    location.pathname.startsWith("/views/") ||
    location.pathname === "/inbox" ||
    location.pathname === "/assistants" ||
    location.pathname.startsWith("/assistants/") ||
    location.pathname === "/tasks" ||
    location.pathname.startsWith("/tasks/") ||
    location.pathname === "/runs" ||
    location.pathname.startsWith("/runs/") ||
    location.pathname === "/settings" ||
    location.pathname.startsWith("/settings/") ||
    location.pathname === "/agents" ||
    location.pathname === "/connectors" ||
    location.pathname === "/routines" ||
    location.pathname.startsWith("/routines/") ||
    (location.pathname.startsWith("/agents/") && memoryScreen === null) ||
    (memoryScreen !== null && isDrawnMemory(memoryScreen));
  const tabItems = [
    ...(hasCompanies
      ? [
          { to: "/", label: "Today", icon: Sun, here: isHome, count: needsCount },
          { to: chatsOn ? "/chats" : "/agents", label: "Team", icon: Users, here: isTeamPath(location.pathname), count: 0 },
          { to: "/tasks", label: "Tasks", icon: ListChecks, here: location.pathname.startsWith("/tasks"), count: 0 },
          { to: "/library", label: "Library", icon: BookOpen, here: isLibraryPath(location.pathname), count: 0 },
        ]
      : []),
    // The chat of computers at API levels 42 to 76.
    ...(standaloneChatOn
      ? [{ to: "/chat", label: "Chat", icon: MessagesSquare, here: isStandaloneChat, count: 0 }]
      : []),
  ];
  const openIn = (agent: Agent) => (chatsOn && canChat(agent) ? chatPath({ agentId: agent.id }) : `/agents/${agent.id}`);
  const search = [
    { to: "/", label: "Today" },
    { to: "/tasks", label: "Tasks" },
    { to: "/agents", label: "Team" },
    { to: "/library", label: "Library" },
    { to: "/memory", label: "Memory" },
  ];

  useKeptScroll(workspacePaneRef);

  useEffect(() => {
    const pane = workspacePaneRef.current;
    if (!pane) return;
    const raw = location.hash;
    if (!raw || raw.length <= 1) return;
    let hashId = raw.slice(1);
    try {
      hashId = decodeURIComponent(hashId);
    } catch {
      return;
    }
    const target = pane.querySelector<HTMLElement>(`#${CSS.escape(hashId)}`);
    if (!target) return;
    target.scrollIntoView({ block: "start" });
  }, [location.hash]);

  return (
    <UnsavedGuardProvider>
      <CastContext.Provider value={cast}>
      <div {...sizedProps(SIDEBAR, sideWidth)} data-chat={inChat || undefined} className={isChats ? "shell shell-bots" : isStandaloneChat ? "shell shell-chat" : "shell"}>
        <a href="#content" className="skip-link">
          Skip to content
        </a>

        <aside className="side" aria-label="Sidebar" data-chat={inChat || undefined}>
          <div className="side-top">
            {hasCompanies ? (
              <CompanySwitcher companies={companies} />
            ) : (
              <Link to="/" className="brand" aria-label="zerohead, Home">
                <Mark running={anyRunning} />
                <span className="brand-name">zerohead</span>
              </Link>
            )}
          <WorkspaceBar
            key={activeCompanyId ?? "none"}
            companyId={activeCompanyId}
            companyName={companies.find((company) => company.id === activeCompanyId)?.name}
            navigation={search}
            agents={state.agents}
            tasks={tasks ?? []}
            agentsLoading={
              Boolean(activeCompanyId) &&
              (state.agentsPending ||
                state.agentsFetching ||
                (!state.agentsError && agentsInvalidated))
            }
            agentsError={Boolean(activeCompanyId) && state.agentsError}
            tasksLoading={
              Boolean(activeCompanyId) &&
              (tasksQuery.isPending ||
                tasksQuery.fetchStatus !== "idle" ||
                (!tasksQuery.isError && tasksInvalidated))
            }
            tasksError={Boolean(activeCompanyId) && tasksQuery.isError}
          />
            <MoreMenu
              variant="top"
              hasCompanies={hasCompanies}
              setupLeft={setup.steps ? setup.left : 0}
              onOpenSetup={() => setSetupOpen(true)}
              onAddComputer={() => setAddComputerOpen(true)}
            />
          </div>
          <ComputerSwitcher onAddComputer={() => setAddComputerOpen(true)} />
          <nav className="nav" aria-label="Main navigation">
            {tabItems
              .filter((item) => item.label !== "Team")
              .map(({ to, label, icon: Icon, here, count }) => (
                <Link key={to} to={to} className="nav-item" aria-current={here ? "page" : undefined}>
                  <Icon className="icon" aria-hidden="true" />
                  {label}
                  {count > 0 ? <NeedsDisc count={count} testId="needs-count-desktop" /> : null}
                  {to === "/chat" && standaloneRunningCount > 0 ? (
                    <span className="nav-note" data-testid="standalone-chat-running">
                      {standaloneRunningCount} replying
                    </span>
                  ) : null}
                </Link>
              ))}
          </nav>

          {hasCompanies ? (
            <section className="side-agents" aria-labelledby="side-agents-label">
              <div className="side-head">
                <h2 className="side-label" id="side-agents-label">
                  <Link to="/agents" aria-current={location.pathname === "/agents" ? "page" : undefined}>Team</Link>
                </h2>
                <Link
                  to={chatsOn ? "/chats" : "/agents"}
                  state={chatsOn ? { newBot: true } : { openNewAgent: true }}
                  className="side-add"
                  aria-label="Add a teammate"
                  title="Add a teammate"
                >
                  <Plus className="icon" aria-hidden="true" />
                </Link>
              </div>
              {rows.length === 0 ? (
                <p className="side-empty">{result ? "Nobody here yet." : "Loading…"}</p>
              ) : null}
              <div className="agents">
                {sections.map(({ team, rows: teamRows }) => (
                  <div
                    key={team?.id ?? "no-team"}
                    className={team ? "side-team team-box" : "side-team"}
                    {...(team ? arrange.teamProps(team) : {})}
                  >
                    {team ? (
                      <p className="side-team-label" id={`side-team-${team.id}`}>
                        {teamPath(team, teams ?? [])}
                      </p>
                    ) : null}
                    <ul
                      className="side-team-list"
                      aria-labelledby={team ? `side-agents-label side-team-${team.id}` : "side-agents-label"}
                    >
                      {teamRows.map(({ agent, line }) => {
                        const waits = needsOf.get(agent.id) ?? 0;
                        const bot = bots?.bots.find((one) => one.agent_id === agent.id);
                        const fresh = newWith(bot);
                        const tag = bot?.lead ? "Lead" : agent.title.trim();
                        const here = [`/chats/${agent.id}`, `/agents/${agent.id}`].some(
                          (path) => location.pathname === path || location.pathname.startsWith(`${path}/`),
                        );
                        return (
                          <li key={agent.id} {...arrange.rowProps(agent)}>
                            <Link
                              to={openIn(agent)}
                              className="agent-row"
                              draggable={false}
                              aria-current={here ? "page" : undefined}
                              aria-keyshortcuts={arrange.on ? "Alt+ArrowUp Alt+ArrowDown" : undefined}
                            >
                              <AgentFace id={agent.id} name={agent.name} ring={line.ring} />
                              <span className="agent-text">
                                <span className="agent-name" data-lead={bot?.lead || undefined} title={tag ? `${agent.name}, ${tag}` : agent.name}>
                                  <span>{agent.name}</span>
                                  {tag ? <span className="role-tag">{tag}</span> : null}
                                </span>
                                {line.more ? (
                                  // The task's title is cut to fit, never what the agent does beside it.
                                  <span className="doing doing-both" title={line.text}>
                                    <span>{line.text.slice(0, -line.more.length)}</span>
                                    <span>{line.more}</span>
                                  </span>
                                ) : (
                                  <span className="doing" data-you={line.needsYou ? "true" : undefined} title={line.text}>
                                    {line.short ?? line.text}
                                  </span>
                                )}
                              </span>
                              {waits > 0 ? (
                                <NeedsDisc count={waits} />
                              ) : fresh > 0 ? (
                                <span className="nav-note">{fresh > 99 ? "99+" : fresh} new</span>
                              ) : null}
                            </Link>
                          </li>
                        );
                      })}
                    </ul>
                  </div>
                ))}
              </div>
              {arrange.feedback}
            </section>
          ) : (
            <div className="side-no-company">
              <Link to="/" className="nav-item">
                <Plus className="icon" aria-hidden="true" />
                Create a company
              </Link>
              {hasPersonalSkills(connection.server) ? (
                <Link to="/skills" className="nav-item" aria-current={location.pathname.startsWith("/skills") ? "page" : undefined}>
                  <Sparkles className="icon" aria-hidden="true" />
                  Skills
                </Link>
              ) : null}
            </div>
          )}

          <div className="side-foot">
            {activeCompanyId ? <SubscriptionLeft agents={state.agents} now={now} /> : null}
            {activeCompanyId ? <MonthlySpend companyId={activeCompanyId} budgets={state.budgets.budgets} /> : null}
            {setup.steps && setup.left > 0 ? (
              <button type="button" className="foot-link" onClick={() => setSetupOpen(true)}>
                {setup.left} setup {setup.left === 1 ? "step" : "steps"} left
              </button>
            ) : null}
            <MoreMenu variant="side" hasCompanies={hasCompanies} />
            <Link
              to="/settings"
              className="nav-item"
              aria-current={location.pathname.startsWith("/settings") ? "page" : undefined}
            >
              <Settings className="icon" aria-hidden="true" />
              Settings
            </Link>
          </div>
        </aside>
        <DragEdge part={SIDEBAR} width={sideWidth} onWidth={setSideWidth} />

        <div className="main" data-settings={/^\/settings(\/|$)/.test(location.pathname) || undefined}>
          {showConnectionBanner ? (
            <div
              role="status"
              aria-live="polite"
              className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--border)] bg-[var(--surface-subtle)] px-4 py-2 text-xs text-[var(--text)]"
            >
              <div className="flex items-center gap-2">
                {isConnecting || updating ? (
                  <Loader2
                    className="h-4 w-4 shrink-0 animate-spin text-[var(--text-secondary)]"
                    aria-hidden="true"
                  />
                ) : (
                  <WifiOff
                    className="h-4 w-4 shrink-0 text-[var(--text-secondary)]"
                    aria-hidden="true"
                  />
                )}
                <span>{bannerMessage}</span>
              </div>
              <div className="flex items-center gap-2">
                {!isConnecting && !updating ? (
                  <Button size="sm" variant="secondary" onClick={reconnectNow}>
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Reconnect
                  </Button>
                ) : null}
                {isRemote ? (
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => {
                      selectComputer(null);
                      const listRoute = listRouteForDetailPath(location.pathname);
                      if (listRoute) void navigate(listRoute);
                    }}
                  >
                    Switch back to This computer
                  </Button>
                ) : null}
              </div>
            </div>
          ) : null}

          {pwaUpdate.needRefresh ? (
            <div
              role="status"
              aria-live="polite"
              className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--border)] bg-[var(--surface-subtle)] px-4 py-2 text-xs text-[var(--text)]"
            >
              <div className="flex items-center gap-2">
                <Download
                  className="h-4 w-4 shrink-0 text-[var(--text-secondary)]"
                  aria-hidden="true"
                />
                <span>A new version of zerohead is ready.</span>
              </div>
              <div className="flex items-center gap-1.5">
                <Button
                  size="sm"
                  variant="primary"
                  onClick={() => void pwaUpdate.applyUpdate()}
                >
                  Reload
                </Button>
                <button
                  type="button"
                  aria-label="Dismiss update notice"
                  onClick={dismissPwaUpdate}
                  className="flex h-9 w-9 items-center justify-center rounded-lg text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] cursor-pointer"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
            </div>
          ) : null}

          <UpdateNotice />
          <TelemetryNotice />

          <main
            id="content"
            ref={workspacePaneRef}
            tabIndex={-1}
            className={
              isStandaloneChat || isChats
                ? "main-area main-area-chat"
                : isSettingsGridRoute
                  ? "main-area main-area-settings"
                  : "main-area main-area-pane"
            }
            data-testid="workspace-pane"
          >
            {isLibraryPath(location.pathname) ? <LibraryTabs /> : null}
            {drawn ? (
              <Outlet key={isStandaloneChat ? "standalone-chat" : (activeCompanyId ?? "none")} />
            ) : (
              <div className="page-wrap">
                <Outlet key={isStandaloneChat ? "standalone-chat" : (activeCompanyId ?? "none")} />
              </div>
            )}
          </main>
        </div>

        {inChat || tabItems.length === 0 ? null : (
          <nav className="tabs" aria-label="Primary navigation">
            {tabItems.map(({ to, label, icon: Icon, here, count }) => (
              <Link key={to} to={to} className="tab" aria-current={here ? "page" : undefined}>
                <Icon className="icon" aria-hidden="true" />
                {label}
                {count > 0 ? <NeedsDisc count={count} testId="needs-count-mobile" /> : null}
              </Link>
            ))}
          </nav>
        )}

        {setup.steps ? (
          <SetupSheet
            open={setupOpen}
            onOpenChange={setSetupOpen}
            steps={setup.steps}
            onDismissNotifications={setup.dismissNotifications}
          />
        ) : null}

        {!hosted && hasRemotes(localConnection.server) ? (
          <AddComputerSheet open={addComputerOpen} onOpenChange={setAddComputerOpen} />
        ) : null}
      </div>
      </CastContext.Provider>
    </UnsavedGuardProvider>
  );
}
