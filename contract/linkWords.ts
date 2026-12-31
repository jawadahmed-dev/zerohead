/** Each link points from the record that holds the field to the record it names. */
export type LinkKind =
  | "top"
  | "reports"
  | "member"
  | "team_under"
  | "team_inside"
  | "assigned"
  | "in_project"
  | "attached"
  | "subtask"
  | "blocks"
  | "mentions"
  | "references"
  | "team_memory"
  | "authored";

/** What a link is called from each of its ends, and in the key. */
export const LINK_WORDS: Record<LinkKind, { key: string; out: string; in: string }> = {
  top: { key: "At the top, under you", out: "At the top of", in: "At the top" },
  reports: { key: "Reports to", out: "Reports to", in: "Leads" },
  member: { key: "Member of team", out: "In team", in: "Members" },
  team_under: { key: "Team under agent", out: "Sits under", in: "Teams under it" },
  team_inside: { key: "Team inside team", out: "Inside", in: "Teams inside it" },
  assigned: { key: "Assigned to", out: "Assigned to", in: "Assigned work" },
  in_project: { key: "Task in project", out: "In project", in: "Tasks in it" },
  attached: { key: "Project attached to agent", out: "Attached projects", in: "Attached to" },
  subtask: { key: "Subtask of", out: "Subtask of", in: "Subtasks" },
  blocks: { key: "Blocks", out: "Blocks", in: "Blocked by" },
  mentions: { key: "Note mentions person", out: "Mentions", in: "Mentioned in" },
  references: { key: "Memory links to page", out: "Links to", in: "Linked from" },
  team_memory: { key: "Team memory", out: "Memory of", in: "Team memory" },
  authored: { key: "Last edited memory", out: "Last edited", in: "Last edited by" },
};
