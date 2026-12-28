import { lazy, Suspense, useEffect, useRef, useState, type ComponentType, type ReactNode } from "react";
import { Link, Navigate, useLocation, useParams } from "react-router";
import {
  Bell,
  Building2,
  ChevronRight,
  Cpu,
  Laptop,
  Search,
  SlidersHorizontal,
} from "lucide-react";
import { useCompanies, useStandaloneChats, useUsageWindows } from "../api/hooks";
import { useApi } from "../api/provider";
import {
  hasChatBridge,
  hasChatParity,
  hasHandoffs,
  hasRemotes,
  hasTelemetry,
  hasTimeLimit,
  hasUpdates,
  hasAllConnectors,
  hasComposio,
  hasComposioDirect,
  hasFallbackModels,
  hasHarnesses,
  hasHireWithoutApproval,
  hasInstanceSettings,
  hasRunsPerHour,
  hasManagedBrowser,
  hasOpenRouter,
  hasOperator,
  hasQuickCapture,
  hasOwnInstructions,
  hasSkills,
  hasSubagentControl,
  hasTemplates,
  hasTrackers,
  hasWorktrees,
} from "../api/serverInfo";
import { ChatBridgeCard } from "../components/ChatBridgeCard";
import { CompanySkillsApprovalCard } from "../components/CompanySkillsApprovalCard";
import { ComposioCard } from "../components/ComposioCard";
import { ConcurrencyCard } from "../components/ConcurrencyCard";
import { RunsPerHourCard } from "../components/RunsPerHourCard";
import { ContinueByItselfCard, RunMinutesCard } from "../components/TimeLimitCards";
import { ConnectorsForAgentsCard } from "../components/ConnectorsForAgentsCard";
import { DefaultFallbackCard } from "../components/DefaultFallbackCard";
import { ExportCompanyCard } from "../components/ExportCompanyCard";
import { HiringCard } from "../components/HiringCard";
import { NotificationsCard } from "../components/NotificationsCard";
import { OpenRouterCard } from "../components/OpenRouterCard";
import { OtherComputersCard } from "../components/OtherComputersCard";
import { OutsideToolsCard } from "../components/OutsideToolsCard";
import { OwnInstructionsCard } from "../components/OwnInstructionsCard";
import { PairDeviceCard } from "../components/PairDeviceCard";
import { RemoteAccessCard } from "../components/RemoteAccessCard";
import { SubscriptionsCard } from "../components/SubscriptionsCard";
import { SubAgentControlCard } from "../components/SubAgentControlCard";
import { TelemetryCard } from "../components/TelemetryCard";
import { ThemeCard } from "../components/ThemeCard";
import { UpdatesCard } from "../components/UpdatesCard";
import { WorkspaceSettingsCard } from "../components/WorkspaceSettingsCard";
import { useHosted } from "../hosted/context";
import {
  findSettings,
  OPERATOR_SETTINGS_PATH,
  parseSettingsSection,
  sectionForSettingsHash,
  SETTINGS_PATHS,
  SETTINGS_SECTIONS,
  settingsSectionMeta,
  type SettingsSection,
} from "../lib/settings";
import { windowsLeft } from "../lib/governance";
import { VoiceCard } from "./settings/VoiceCard";
import { BrowserCard } from "./settings/BrowserCard";
import { OperatorCard } from "./settings/OperatorCard";
import { TrackersCard } from "./settings/TrackersCard";
import { CompanyHandoffsCard } from "./settings/HandoffsCard";
import { AgentToolsSummaryCard } from "./settings/AgentToolsSummaryCard";
import {
  ConnectionCard,
  PairedDevicesCard,
  ThisDeviceCard,
} from "./settings/ConnectionCards";

// The hosted app's own card. In the build the computer serves this is `null`, and the code is not
// part of the bundle.
const NewsByEmailCard = __ZEROHEAD_HOSTED__
  ? lazy(() => import("../hosted/marketing").then((m) => ({ default: m.NewsByEmailCard })))
  : null;

const SECTION_ICONS: Record<SettingsSection, ComponentType<{ className?: string; "aria-hidden"?: boolean }>> = {
  general: SlidersHorizontal,
  company: Building2,
  tools: Cpu,
  notifications: Bell,
  devices: Laptop,
};

/** What most owners never need. A link to something in it opens it. */
function Advanced({ open, children }: { open: boolean; children: ReactNode }) {
  const [shown, setShown] = useState(open);
  const [linked, setLinked] = useState(open);
  if (linked !== open) {
    setLinked(open);
    if (open) setShown(true);
  }
  return (
    <details className="settings-advanced" open={shown} onToggle={(event) => setShown(event.currentTarget.open)}>
      <summary>
        <ChevronRight aria-hidden="true" />
        Advanced
      </summary>
      <div className="settings-cards">{children}</div>
    </details>
  );
}

export interface SettingsPageProps {
  /** Overrides the URL `:section` param when mounting a specific section directly. */
  section?: SettingsSection;
}

export function SettingsPage({ section: propSection }: SettingsPageProps = {}) {
  const { connection, localConnection, activeCompanyId, isRemote } = useApi();
  const usage = useUsageWindows().data;
  const hosted = useHosted();
  const companiesQuery = useCompanies();
  const params = useParams<{ section?: string }>();
  const location = useLocation();

  const legacyTarget =
    !propSection && !params.section ? sectionForSettingsHash(location.hash) : null;
  const parsedParam = params.section ? parseSettingsSection(params.section) : null;
  const activeSection: SettingsSection = propSection ?? parsedParam ?? "general";

  const [search, setSearch] = useState("");
  const contentRef = useRef<HTMLDivElement>(null);
  const navRef = useRef<HTMLElement>(null);

  // On a phone the sections are a strip that scrolls sideways, and the last ones start outside it.
  useEffect(() => {
    const nav = navRef.current;
    const current = nav?.querySelector<HTMLElement>('[aria-current="page"]');
    if (nav && current) nav.scrollLeft = current.offsetLeft - nav.offsetLeft - (nav.clientWidth - current.offsetWidth) / 2;
  }, [activeSection]);

  // Scroll anchored cards into view on deep links (e.g. /settings/tools#composio).
  // Skip while redirecting a legacy `/settings#<hash>` URL so scroll runs after mount.
  // Re-align briefly as sibling async cards resize, stopping immediately on user interaction.
  useEffect(() => {
    if (legacyTarget || !location.hash) return;
    const id = location.hash.slice(1);
    if (!id) return;
    let active = true;
    const scrollTarget = () => {
      if (!active) return;
      document.getElementById(id)?.scrollIntoView?.({ block: "start" });
    };
    const stop = () => {
      active = false;
    };
    scrollTarget();
    const frame =
      typeof window !== "undefined" && typeof window.requestAnimationFrame === "function"
        ? window.requestAnimationFrame(scrollTarget)
        : null;
    const observer =
      typeof ResizeObserver !== "undefined" && contentRef.current
        ? new ResizeObserver(scrollTarget)
        : null;
    if (observer && contentRef.current) observer.observe(contentRef.current);
    const timer = typeof window !== "undefined" ? window.setTimeout(stop, 1500) : null;
    if (typeof window !== "undefined") {
      window.addEventListener("wheel", stop, { passive: true, once: true });
      window.addEventListener("pointerdown", stop, { passive: true, once: true });
      window.addEventListener("touchstart", stop, { passive: true, once: true });
      window.addEventListener("keydown", stop, { once: true });
    }
    return () => {
      active = false;
      if (frame !== null && typeof window.cancelAnimationFrame === "function") {
        window.cancelAnimationFrame(frame);
      }
      if (timer !== null) window.clearTimeout(timer);
      observer?.disconnect();
      if (typeof window !== "undefined") {
        window.removeEventListener("wheel", stop);
        window.removeEventListener("pointerdown", stop);
        window.removeEventListener("touchstart", stop);
        window.removeEventListener("keydown", stop);
      }
    };
  }, [activeSection, location.hash, legacyTarget]);

  if (legacyTarget) {
    return <Navigate to={`/settings/${legacyTarget}${location.hash}`} replace />;
  }

  if (!propSection && params.section && !parsedParam) {
    return <Navigate to={SETTINGS_PATHS.general} replace />;
  }

  const companies = companiesQuery.data;
  const hasCompanies =
    companies !== undefined ? companies.length > 0 : activeCompanyId !== null;
  const activeCompany =
    (companies ?? []).find((company) => company.id === activeCompanyId) ?? null;

  const server = connection.server;
  const visibleSections = hasCompanies
    ? SETTINGS_SECTIONS
    : SETTINGS_SECTIONS.filter((item) => item.id !== "company");

  const without = new Set(
    Object.entries({
      concurrency: hasInstanceSettings(server),
      "runs-per-hour": hasRunsPerHour(server),
      "time-limit": hasTimeLimit(server),
      "continue-by-itself": hasTimeLimit(server),
      updates: hasUpdates(server),
      "usage-statistics": hasTelemetry(server),
      instructions: hasOwnInstructions(server),
      hiring: hasHireWithoutApproval(server),
      "company-skills": hasSkills(server),
      "subagent-control": hasSubagentControl(server),
      connectors: hasAllConnectors(server),
      "outside-tools": hasComposioDirect(server),
      handoffs: hasHandoffs(server),
      worktrees: hasWorktrees(server),
      "fallback-models": hasFallbackModels(server),
      "company-bundle": hasTemplates(server),
      subscriptions: windowsLeft(usage ?? [], Date.now()).length > 0,
      "agent-tools": hasHarnesses(server),
      openrouter: hasOpenRouter(server),
      browser: hasManagedBrowser(server),
      trackers: hasTrackers(server),
      composio: hasComposio(server),
      voice: hasQuickCapture(server),
      operator: hasOperator(server),
      "chat-bridge": hasChatBridge(server),
      "pair-device": !hosted && !isRemote,
      "other-computers": !hosted && hasRemotes(localConnection.server),
    }).flatMap(([hash, there]) => (there ? [] : [hash])),
  );
  const found = search.trim() ? findSettings(search, visibleSections, without) : null;

  const meta = settingsSectionMeta(activeSection);
  const hasAutonomyCards =
    hasOwnInstructions(server) ||
    hasHireWithoutApproval(server) ||
    hasSkills(server) ||
    hasComposioDirect(server) ||
    hasAllConnectors(server) ||
    hasSubagentControl(server);
  const hasExecutionCards =
    hasWorktrees(server) || hasFallbackModels(server) || hasTemplates(server);
  const hasToolsCards =
    hasHarnesses(server) ||
    hasOperator(server) ||
    hasManagedBrowser(server) ||
    hasTrackers(server) ||
    hasOpenRouter(server) ||
    hasComposio(server) ||
    hasQuickCapture(server);

  return (
    <div className="settings-page" data-testid="settings-page" data-section={activeSection}>
      <div className="settings-shell">
        <header className="settings-header">
          <h1 className="say">Settings</h1>
          <label className="settings-search">
            <Search className="icon" aria-hidden="true" />
            <input
              type="search"
              aria-label="Search settings"
              placeholder="Search settings"
              autoComplete="off"
              value={search}
              onChange={(event) => setSearch(event.target.value)}
            />
          </label>
        </header>

        <div className="settings-grid">
          <nav ref={navRef} className="settings-nav" aria-label="Settings sections">
            {visibleSections.map((item) => {
              const Icon = SECTION_ICONS[item.id];
              const isActive = item.id === activeSection;
              return (
                <Link
                  key={item.id}
                  to={item.path}
                  aria-current={isActive ? "page" : undefined}
                  className="settings-nav-item"
                >
                  <Icon className="settings-nav-icon" aria-hidden={true} />
                  <span className="settings-nav-text">
                    <span className="settings-nav-label">{item.label}</span>
                    {item.id === "company" && activeCompany ? (
                      <span className="settings-nav-sub">{activeCompany.name}</span>
                    ) : null}
                  </span>
                </Link>
              );
            })}
          </nav>

          <div ref={contentRef} className="settings-content">
            {found ? (
              <Found found={found} query={search.trim()} onOpen={() => setSearch("")} />
            ) : (
              <>
                <div className="settings-about">
                  <h2>{meta.label}</h2>
                  <p>{meta.description}</p>
                </div>
            {activeSection === "general" ? (
              <div className="settings-cards">
                <ThemeCard />
                {hasChatParity(server) && <OldChatsLink />}
                {hasInstanceSettings(server) || hasRunsPerHour(server) ? (
                  <div className="settings-lines">
                    {hasInstanceSettings(server) ? <ConcurrencyCard /> : null}
                    {hasRunsPerHour(server) ? <RunsPerHourCard /> : null}
                    <RunMinutesCard />
                    <ContinueByItselfCard />
                  </div>
                ) : null}
                <UpdatesCard />
                <TelemetryCard />
                {/* The account's own choice, at the service: a device paired with a code has no account. */}
                {NewsByEmailCard && hosted?.account ? (
                  <Suspense fallback={null}>
                    <NewsByEmailCard />
                  </Suspense>
                ) : null}
              </div>
            ) : null}

            {activeSection === "company" ? (
              !hasCompanies ? (
                <div className="settings-empty" data-testid="settings-no-company">
                  <p>
                    Company policies apply once you create a company. Your install-wide tools,
                    notifications and devices stay available here.
                  </p>
                  <div className="settings-empty-actions">
                    <Link to={SETTINGS_PATHS.general} className="settings-empty-link">
                      Back to General
                    </Link>
                    <Link to="/" className="settings-empty-link">
                      Create a company
                    </Link>
                  </div>
                </div>
              ) : !activeCompanyId ? null : !hasAutonomyCards && !hasExecutionCards ? (
                <div className="settings-empty" data-testid="settings-company-unsupported">
                  <p>
                    This computer&apos;s zerohead is older than this app and has no company-wide
                    policy settings yet.
                  </p>
                </div>
              ) : (
                <>
                  {hasAutonomyCards ? (
                    <section className="settings-group" aria-labelledby="settings-group-autonomy">
                      <p id="settings-group-autonomy" className="settings-group-label">
                        What they may do alone
                      </p>
                      <div className="settings-cards">
                        <div className="settings-lines">
                          <OutsideToolsCard />
                          <HiringCard />
                          <OwnInstructionsCard />
                          <CompanySkillsApprovalCard />
                          <SubAgentControlCard />
                          <ConnectorsForAgentsCard />
                        </div>
                        <CompanyHandoffsCard />
                      </div>
                    </section>
                  ) : null}

                  {hasExecutionCards ? (
                    <section className="settings-group" aria-labelledby="settings-group-execution">
                      <p id="settings-group-execution" className="settings-group-label">
                        How they work
                      </p>
                      <div className="settings-cards">
                        <WorkspaceSettingsCard />
                        <DefaultFallbackCard />
                        <ExportCompanyCard />
                      </div>
                    </section>
                  ) : null}
                </>
              )
            ) : null}

            {activeSection === "tools" ? (
              hasToolsCards ? (
                <div className="settings-cards">
                  <SubscriptionsCard />
                  <AgentToolsSummaryCard />
                  <OpenRouterCard />
                  <BrowserCard />
                  <TrackersCard />
                  <ComposioCard />
                  <VoiceCard />
                  {hasOperator(server) ? (
                    <Advanced open={location.pathname + location.hash === OPERATOR_SETTINGS_PATH}>
                      <OperatorCard />
                    </Advanced>
                  ) : null}
                </div>
              ) : (
                <div className="settings-empty" data-testid="settings-tools-unsupported">
                  <p>
                    This computer&apos;s zerohead is older than this app and does not report agent
                    tools, OpenRouter or Composio settings yet.
                  </p>
                </div>
              )
            ) : null}

            {activeSection === "notifications" ? (
              <div className="settings-cards">
                <NotificationsCard />
                <ChatBridgeCard />
              </div>
            ) : null}

            {activeSection === "devices" ? (
              <div className="settings-cards">
                <ConnectionCard />
                <ThisDeviceCard />
                {hosted || isRemote ? null : <PairDeviceCard />}
                <RemoteAccessCard />
                <OtherComputersCard />
                <PairedDevicesCard />
              </div>
            ) : null}
              </>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}

/** What the search found, in place of a section. */
function Found({ found, query, onOpen }: { found: ReturnType<typeof findSettings>; query: string; onOpen: () => void }) {
  return (
    <>
      <p className="settings-found" role="status">
        {found.length === 0 ? `No setting matches “${query}”.` : `${found.length} ${found.length === 1 ? "setting" : "settings"}`}
      </p>
      {found.length > 0 ? (
        <ul className="settings-lines settings-results">
          {found.map(({ to, label, section }) => (
            <li key={to}>
              <Link to={to} onClick={onOpen}>
                <b>{label}</b>
                <span>{section}</span>
              </Link>
            </li>
          ))}
        </ul>
      ) : null}
    </>
  );
}

function OldChatsLink() {
  const { data } = useStandaloneChats(true);
  return data?.length ? <Link className="btn" to="/chat">Old chats</Link> : null;
}
