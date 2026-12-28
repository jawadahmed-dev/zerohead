import { Link, useLocation } from "react-router";
import { useApi } from "../api/provider";
import { hasAudioAttachments, hasMediaLibrary, hasPersonalSkills } from "../api/serverInfo";

/** The parts of the Library (plan/56): the company's pages, its files and its skills. */
export function LibraryTabs() {
  const { pathname, search } = useLocation();
  const type = pathname === "/media" ? new URLSearchParams(search).get("type") : null;
  const { activeCompanyId, connection } = useApi();
  const tabs = [
    ...(activeCompanyId
      ? [{ to: "/library", label: "Everything" }, { to: "/memory", label: "Pages" }]
      : []),
    ...(activeCompanyId && hasMediaLibrary(connection.server)
      ? [
          { to: "/media?type=image", label: "Pictures", here: type === "image" },
          { to: "/media?type=video", label: "Video", here: type === "video" },
          ...(hasAudioAttachments(connection.server) ? [{ to: "/media?type=audio", label: "Sound", here: type === "audio" }] : []),
          { to: "/media", label: "All files", here: pathname === "/media" && !["image", "video", "audio"].includes(type ?? "") },
        ]
      : []),
    ...(hasPersonalSkills(connection.server) ? [{ to: "/skills", label: "Skills" }] : []),
  ];
  if (tabs.length < 2) return null;
  return (
    <nav className="library-tabs" aria-label="Library">
      {tabs.map(({ to, label, here = pathname === to || pathname.startsWith(`${to}/`) }: { to: string; label: string; here?: boolean }) => (
        <Link key={to} to={to} aria-current={here ? "page" : undefined}>
          {label}
        </Link>
      ))}
    </nav>
  );
}
