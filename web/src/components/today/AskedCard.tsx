import { useMemo } from "react";
import { useUiBlocks } from "../../api/hooks";
import type { CompanyId, InboxItem } from "../../api/types";
import { cleanInboxText } from "../../lib/inbox";
import { ContinueWork } from "../ContinueWork";
import { NeedCard } from "../handoffs/NeedCard";

/**
 * What an agent asked, answered on Today. A limit, and a decision that is a card with several fields,
 * have their own controls in the Inbox, so they lead there.
 */
export function AskedCard({
  companyId,
  item,
  bot,
  href,
  names,
  slim = false,
}: {
  companyId: CompanyId;
  item: InboxItem;
  bot: string;
  href: string | null;
  names: ReadonlyMap<string, string>;
  /** One line, after the first need. */
  slim?: boolean;
}) {
  const blocks = useUiBlocks(companyId).data;
  const elsewhere =
    item.kind === "run_limit" ||
    blocks?.some((block) => block.inbox_item_id === item.id && block.status === "active" && block.kind === "decision_card");
  const shown = useMemo(
    () => ({
      ...item,
      title: cleanInboxText(item.title, names, { fallbackIfEmpty: true }),
      body: cleanInboxText(item.body, names),
      ...(elsewhere ? { kind: "note" as const, options: [] } : {}),
    }),
    [elsewhere, item, names],
  );
  return (
    <NeedCard
      companyId={companyId}
      item={shown}
      bot={bot}
      slim={slim}
      act={item.kind === "time_limit" && item.run_id ? <ContinueWork companyId={companyId} runId={item.run_id} /> : undefined}
      look={
        elsewhere
          ? { href: "/inbox", label: item.kind === "run_limit" ? "Look at it" : "Decide" }
          : href
            ? { href, label: "Look first" }
            : undefined
      }
    />
  );
}
