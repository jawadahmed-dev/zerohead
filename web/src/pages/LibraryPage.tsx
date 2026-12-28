import { useInfiniteQuery } from "@tanstack/react-query";
import { Plus, Search } from "lucide-react";
import { useDeferredValue, useEffect, useMemo, useState } from "react";
import { Link } from "react-router";
import { queryKeys } from "../api/events";
import { useKnownAgents, useMemoryPages, useMemorySearch } from "../api/hooks";
import { useApi } from "../api/provider";
import { hasMediaLibrary } from "../api/serverInfo";
import type { CompanyId, MemoryPageInfo, MemorySnippetPart } from "../api/types";
import { AgentFace } from "../components/AgentFace";
import { AttachmentLightbox } from "../components/attachments/AttachmentLightbox";
import { SearchSnippet } from "../components/memory/SearchSnippet";
import { ErrorState, OfflineState } from "../components/ui";
import { agoWords } from "../lib/agentsState";
import { formatErrorMessage } from "../lib/errors";
import { makerOf, mergeLibrary } from "../lib/library";
import { getMemoryFolder, MEMORY_FOLDERS, memoryPageHref } from "../lib/memory";
import { agentDisplayName } from "../lib/team";
import { useNow } from "../lib/useNow";
import { MediaTile, scopeFor } from "./MediaPage";
import "../styles/media.css";

const SHOWN = 48;

/** The Library's first screen (plan/56): everything the team wrote and made, newest first. */
export function LibraryPage() {
  const { activeCompanyId } = useApi();
  return activeCompanyId ? <Everything key={activeCompanyId} companyId={activeCompanyId} /> : null;
}

function Everything({ companyId }: { companyId: CompanyId }) {
  const { connection, client, reconnectNow } = useApi();
  const now = useNow(true, 30_000);
  const [search, setSearch] = useState("");
  const [query, setQuery] = useState("");
  const [maker, setMaker] = useState("");
  const [limit, setLimit] = useState(SHOWN);
  const [openId, setOpenId] = useState<string | null>(null);
  useEffect(() => {
    const timer = setTimeout(() => setQuery(search.trim()), 250);
    return () => clearTimeout(timer);
  }, [search]);
  useEffect(() => setLimit(SHOWN), [query, maker]);

  const known = useKnownAgents(companyId).data;
  const pages = useMemoryPages(companyId);
  const found = useMemorySearch(companyId, query);
  const withMedia = hasMediaLibrary(connection.server);
  const filters = {
    media_only: true,
    ...(maker === "owner" ? { owner_only: true } : maker ? { agent_id: maker } : {}),
    ...(query ? { query } : {}),
  };
  const media = useInfiniteQuery({
    queryKey: [...queryKeys.mediaLibrary(companyId), filters],
    enabled: withMedia && connection.state === "connected",
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      client.rpc("attachments.list_company", { company_id: companyId, ...filters, ...(pageParam ? { cursor: pageParam } : {}) }),
    getNextPageParam: (page) => page.next_cursor,
  });

  const snippets = useMemo(
    () => new Map<string, MemorySnippetPart[]>((query ? (found.data ?? []) : []).map((hit) => [hit.path, hit.snippet])),
    [found.data, query],
  );
  const { items, held } = useMemo(() => {
    const mine = (pages.data ?? []).filter((page) => {
      if (query && !snippets.has(page.path) && !page.title.toLowerCase().includes(query.toLowerCase())) return false;
      return !maker || makerOf({ kind: "page", key: "", at: 0, page }) === maker;
    });
    return mergeLibrary(mine, media.data?.pages.flatMap((page) => page.items) ?? [], media.hasNextPage);
  }, [maker, media.data, media.hasNextPage, pages.data, query, snippets]);
  const shown = useDeferredValue(items.slice(0, limit));
  const nameOf = (id: string | null) => {
    if (id === "owner") return "You";
    const agent = known?.find((one) => one.id === id);
    return agent ? agentDisplayName(agent) : null;
  };

  const previews = shown.flatMap((item) => (item.kind === "media" ? [item.media] : []));
  const index = previews.findIndex((item) => item.attachment.id === openId);
  const current = previews[index];
  const loading = pages.isPending || (withMedia && media.isPending) || (query !== "" && found.isPending);
  const offline = pages.data === undefined && !pages.isError && connection.state !== "connected";
  const failed = pages.error ?? media.error ?? (query ? found.error : null);
  const more = items.length > limit || held > 0 || media.hasNextPage;

  return (
    <div className="home library-page">
      <div className="home-body">
        <div className="col">
          <header className="library-top">
            <h1 className="say">Library</h1>
            <label className="library-search">
              <Search className="icon" aria-hidden="true" />
              <input
                type="search"
                aria-label="Search everything"
                placeholder="Search everything"
                autoComplete="off"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
              />
            </label>
            <select className="library-maker" aria-label="Made by" value={maker} onChange={(event) => setMaker(event.target.value)}>
              <option value="">Made by anyone</option>
              <option value="owner">You</option>
              {known?.filter((agent) => !agent.deleted_at).map((agent) => (
                <option key={agent.id} value={agent.id}>{agentDisplayName(agent)}</option>
              ))}
            </select>
            <Link to="/memory/new" className="btn btn-main">
              <Plus className="icon" aria-hidden="true" />
              Write a page
            </Link>
          </header>

          {offline ? (
            <OfflineState resource="the Library" onReconnect={reconnectNow} />
          ) : failed ? (
            <ErrorState
              message={formatErrorMessage(failed, "Could not load all of the Library.")}
              onRetry={() => {
                if (pages.isError) void pages.refetch();
                if (media.isError) void media.refetch();
                if (query && found.isError) void found.refetch();
              }}
            />
          ) : null}
          {!offline && loading ? <p className="home-note" role="status">Loading.</p> : null}
          {!loading && !failed && items.length === 0 && !more ? (
            <p className="home-note" role="status">
              {query || maker ? "Nothing here matches." : "Nothing here yet. What your team writes and makes comes here."}
            </p>
          ) : null}

          <ul className="library-grid">
            {shown.map((item) => {
              const id = makerOf(item);
              const by = { id: id === "owner" ? null : id, name: nameOf(id), when: item.at ? agoWords(item.at, now) : null };
              return (
                <li key={item.key}>
                  {item.kind === "page" ? (
                    <PageTile page={item.page} snippet={snippets.get(item.page.path)} by={by} />
                  ) : (
                    <>
                      <MediaTile brief item={item.media} companyId={companyId} onOpen={() => setOpenId(item.media.attachment.id)} />
                      <Maker {...by} />
                    </>
                  )}
                </li>
              );
            })}
          </ul>
          {more && !loading ? (
            <button
              type="button"
              className="btn library-more"
              disabled={media.isFetchingNextPage}
              onClick={() => {
                setLimit((count) => count + SHOWN);
                if (media.hasNextPage && items.length <= limit + SHOWN) void media.fetchNextPage();
              }}
            >
              {media.isFetchingNextPage ? "Loading…" : "Show more"}
            </button>
          ) : null}
        </div>
      </div>
      {current ? (
        <AttachmentLightbox
          images={previews.map((item) => item.attachment)}
          scope={scopeFor(current, companyId)}
          index={index}
          onIndexChange={(next) => setOpenId(previews[next]!.attachment.id)}
          onClose={() => setOpenId(null)}
        />
      ) : null}
    </div>
  );
}

interface By {
  id: string | null;
  name: string | null;
  when: string | null;
}

function Maker({ id, name, when }: By) {
  return (
    <p className="library-by">
      {id && name ? <AgentFace id={id} name={name} mood="idle" small /> : null}
      {[name, when].filter(Boolean).join(", ")}
    </p>
  );
}

function PageTile({ page, snippet, by }: { page: MemoryPageInfo; snippet?: MemorySnippetPart[]; by: By }) {
  const folder = MEMORY_FOLDERS.find((one) => one.id === getMemoryFolder(page.path))?.title;
  return (
    <Link to={memoryPageHref(page.path)} className="library-card">
      <span className="library-title">{page.title}</span>
      {snippet?.length ? <SearchSnippet parts={snippet} /> : folder ? <span className="library-kind">{folder}</span> : null}
      <Maker {...by} />
    </Link>
  );
}
