import * as DropdownMenu from "@radix-ui/react-dropdown-menu";
import {
  Activity,
  Check,
  ClipboardCheck,
  Ellipsis,
  FolderGit2,
  Inbox,
  Play,
  PanelsTopLeft,
  ListChecks,
  Monitor,
  Plug,
  Plus,
  Repeat,
  Settings,
  Sparkles,
  Wallet,
  Waypoints,
} from "lucide-react";
import { Link, useLocation, useNavigate } from "react-router";
import { useApi } from "../api/provider";
import { hasLenses, hasInbox, hasPersonalSkills, hasRemotes, hasRoutines, type ServerInfo } from "../api/serverInfo";
import type { RemoteId } from "../api/types";
import { listRouteForDetailPath } from "../lib/routes";
import { useUnsavedGuard } from "./UnsavedGuard";

/** What More holds (plan/07 §3), in this order. */
export const MORE_ITEMS = [
  { to: "/inbox", label: "Inbox", icon: Inbox, match: ["/inbox"] },
  { to: "/graph", label: "Graph", icon: Waypoints, match: ["/graph"] },
  // Only on a computer that keeps routines (`ROUTINES_API_LEVEL`).
  { to: "/routines", label: "Routines", icon: Repeat, match: ["/routines"] },
  { to: "/views", label: "Views", icon: PanelsTopLeft, match: ["/views"] },
  { to: "/projects", label: "Projects", icon: FolderGit2, match: ["/projects"] },
  { to: "/runs", label: "Runs", icon: Play, match: ["/runs"] },
  { to: "/budgets", label: "Spending", icon: Wallet, match: ["/budgets", "/usage"] },
  { to: "/connectors", label: "Connectors", icon: Plug, match: ["/connectors"] },
  { to: "/activity", label: "Activity", icon: Activity, match: ["/activity"] },
  { to: "/approvals", label: "Approvals", icon: ClipboardCheck, match: ["/approvals"] },
  // With a company they are in the Library.
  { to: "/skills", label: "Skills", icon: Sparkles, match: ["/skills"] },
  { to: "/settings", label: "Settings", icon: Settings, match: ["/settings"] },
] as const;

export function visibleMoreItems(server: ServerInfo | null, hasCompanies: boolean) {
  if (!hasCompanies) {
    return MORE_ITEMS.filter((item) => item.to === "/settings" || (item.to === "/skills" && hasPersonalSkills(server)));
  }
  return MORE_ITEMS.filter((item) =>
    item.to !== "/skills" &&
    (item.to !== "/routines" || hasRoutines(server)) &&
    (item.to !== "/views" || hasLenses(server)) &&
    (item.to !== "/inbox" || hasInbox(server)),
  );
}

/**
 * The More menu: the screens that are in no place of their own yet (plan/56). `variant` picks the
 * trigger's look: an item of the sidebar, or a button in the phone's top row. There it also has
 * Settings, the setup steps and the computers, because the sidebar's foot is not shown.
 */
export function MoreMenu({
  variant,
  hasCompanies = true,
  setupLeft = 0,
  onOpenSetup,
  onAddComputer,
}: {
  variant: "side" | "top";
  hasCompanies?: boolean;
  setupLeft?: number;
  onOpenSetup?: () => void;
  onAddComputer?: () => void;
}) {
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const { hosted, connection, localConnection, remotes, activeRemoteId, selectComputer } = useApi();
  const { confirmLeave } = useUnsavedGuard();
  const items = visibleMoreItems(connection.server, hasCompanies).filter(
    // The sidebar has Settings under this menu.
    (item) => variant === "top" || item.to !== "/settings",
  );
  const current = items.some((item) => item.match.some((m) => pathname === m || pathname.startsWith(`${m}/`)));

  const showPhoneComputers =
    variant === "top" &&
    !hosted &&
    hasRemotes(localConnection.server) &&
    (remotes.length > 0 || activeRemoteId !== null);

  function switchComputer(nextId: RemoteId | null) {
    if (nextId === activeRemoteId) return;
    confirmLeave(() => {
      selectComputer(nextId);
      const listRoute = listRouteForDetailPath(pathname);
      if (listRoute) {
        void navigate(listRoute);
      }
    });
  }

  return (
    <DropdownMenu.Root modal={false}>
      <DropdownMenu.Trigger asChild>
        <button
          type="button"
          className={variant === "side" ? "nav-item" : "icon-btn side-more"}
          data-current={current ? "true" : undefined}
        >
          <Ellipsis className="icon" aria-hidden="true" />
          <span className={variant === "side" ? undefined : "sr-only"}>More</span>
        </button>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content
          className="menu"
          side={variant === "side" ? "right" : "bottom"}
          align="end"
          sideOffset={8}
          collisionPadding={8}
        >
          {!hasCompanies ? (
            <DropdownMenu.Item asChild>
              <Link
                to="/"
                className="menu-item"
                data-current={pathname === "/" ? "true" : undefined}
                aria-current={pathname === "/" ? "page" : undefined}
              >
                <Plus className="icon" aria-hidden="true" />
                Create company
              </Link>
            </DropdownMenu.Item>
          ) : null}
          {items.map(({ to, label, icon: Icon, match }) => {
            const here = match.some((m) => pathname === m || pathname.startsWith(`${m}/`));
            return (
              <DropdownMenu.Item key={to} asChild>
                <Link
                  to={to}
                  className="menu-item"
                  data-current={here ? "true" : undefined}
                  aria-current={here ? "page" : undefined}
                >
                  <Icon className="icon" aria-hidden="true" />
                  {label}
                </Link>
              </DropdownMenu.Item>
            );
          })}
          {variant === "top" && setupLeft > 0 && onOpenSetup ? (
            <DropdownMenu.Item className="menu-item" onSelect={onOpenSetup}>
              <ListChecks className="icon" aria-hidden="true" />
              {setupLeft} setup {setupLeft === 1 ? "step" : "steps"} left
            </DropdownMenu.Item>
          ) : null}
          {showPhoneComputers ? (
            <>
              <DropdownMenu.Separator className="menu-sep" />
              <DropdownMenu.Label className="menu-label">Computer</DropdownMenu.Label>
              <DropdownMenu.Item
                className="menu-item"
                data-current={activeRemoteId === null ? "true" : undefined}
                onSelect={() => switchComputer(null)}
              >
                <Monitor className="icon" aria-hidden="true" />
                <span className="computer-menu-label">This computer</span>
                {activeRemoteId === null ? (
                  <Check className="menu-check" aria-hidden="true" />
                ) : null}
              </DropdownMenu.Item>
              {remotes.map((remote) => {
                const selected = remote.id === activeRemoteId;
                return (
                  <DropdownMenu.Item
                    key={remote.id}
                    className="menu-item"
                    data-current={selected ? "true" : undefined}
                    onSelect={() => switchComputer(remote.id)}
                  >
                    <Monitor className="icon" aria-hidden="true" />
                    <span className="computer-menu-label">{remote.name}</span>
                    {selected ? (
                      <Check className="menu-check" aria-hidden="true" />
                    ) : null}
                  </DropdownMenu.Item>
                );
              })}
              {onAddComputer ? (
                <DropdownMenu.Item className="menu-item" onSelect={onAddComputer}>
                  <Plus className="icon" aria-hidden="true" />
                  Add a computer…
                </DropdownMenu.Item>
              ) : null}
            </>
          ) : null}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
