import type { MediaLibraryItem, MemoryPageInfo } from "../api/types";

/** What the Library holds: a page the team wrote, or a file it made or was given (plan/56 §2). */
export type LibraryItem =
  | { kind: "page"; key: string; at: number; page: MemoryPageInfo }
  | { kind: "media"; key: string; at: number; media: MediaLibraryItem };

/** Who made something: "owner", an agent's ID, or null when the computer cannot say. */
export function makerOf(item: LibraryItem): string | null {
  if (item.kind === "media") return item.media.attachment.agent_id ?? "owner";
  const id = item.page.changed_by?.id;
  if (!id || id === "system") return null;
  return id === "user" ? "owner" : id.replace(/^agent:/, "");
}

/**
 * Pages and files in one list, newest first. The computer gives files in parts, so what is older than
 * the last file it gave waits until the next part is there: else a file would come up above it later.
 */
export function mergeLibrary(
  pages: readonly MemoryPageInfo[],
  media: readonly MediaLibraryItem[],
  moreMedia: boolean,
): { items: LibraryItem[]; held: number } {
  const all: LibraryItem[] = [
    ...pages.map((page): LibraryItem => ({ kind: "page", key: `page:${page.path}`, at: page.changed_at ?? 0, page })),
    ...media.map((one): LibraryItem => ({ kind: "media", key: `media:${one.attachment.id}`, at: one.attachment.created_at, media: one })),
  ].sort((a, b) => b.at - a.at || a.key.localeCompare(b.key));
  const last = moreMedia ? media.at(-1)?.attachment.created_at : undefined;
  const items = last === undefined ? all : all.filter((item) => item.at >= last);
  return { items, held: all.length - items.length };
}
