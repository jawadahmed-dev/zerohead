import type { Attachment } from "../api/types";

const formats: Record<string, [string, string]> = {
  "application/pdf": ["PDF", "pdf"],
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": ["XLSX", "xlsx"],
  "text/csv": ["CSV", "csv"],
  "text/plain": ["Text", "txt"],
  "text/markdown": ["Markdown", "md"],
};

export function documentLabel(file: Attachment) {
  return formats[file.mime_type ?? ""]?.[0] ?? "Document";
}

/** The title may have been written by an agent. Use the computer's verified suffix. */
export function downloadName(file: Attachment) {
  if (file.kind !== "document") return file.title;
  const ext = formats[file.mime_type ?? ""]?.[1] ?? "bin";
  const name = file.title.replace(/[^\p{L}\p{N} _.-]/gu, "_").trim().slice(0, 100) || "Document";
  return name.toLowerCase().endsWith(`.${ext}`) ? name : `${name}.${ext}`;
}

// Only the bounded preview prefix is passed here. Preserve quoted line breaks and
// doubled quotes, and display formulas as ordinary text. Never build a huge grid.
export function csvPreview(text: string) {
  const rows: string[][] = [];
  let row: string[] = [], field = "", quoted = false, clipped = false;
  function cell() {
    if (row.length < 40) row.push(field);
    else clipped = true;
    field = "";
  }
  for (let i = 0; i < text.length; i++) {
    if (rows.length === 100) return { rows, clipped: true };
    const c = text[i]!;
    if (quoted) {
      if (c !== '"') field += c;
      else if (text[i + 1] === '"') { field += c; i++; }
      else quoted = false;
    } else if (!field && c === '"') quoted = true;
    else if (c === ",") cell();
    else if (c === "\r" || c === "\n") {
      if (c === "\r" && text[i + 1] === "\n") i++;
      cell();
      rows.push(row);
      row = [];
    } else field += c;
  }
  if (row.length || field || text.endsWith('"')) {
    cell();
    rows.push(row);
  }
  return { rows, clipped };
}
