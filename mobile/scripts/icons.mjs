// Write Lucide.kt from the website's pinned Lucide package and the apps' Kotlin sources.
//
//   pnpm --dir site install --frozen-lockfile
//   node mobile/scripts/icons.mjs              (from the repository's root or anywhere)
//
// Keep the existing palette even where an icon has no caller in this checkout.
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const palette = `Activity AlertCircle AlertOctagon AlertTriangle Archive ArchiveRestore ArrowDown ArrowLeft
ArrowRight ArrowRightLeft ArrowUp ArrowUpCircle ArrowUpRight AudioLines Ban Bell BellOff BellRing BookMarked
BookOpen Bot Building2 ChartNoAxesColumn Check CheckCircle2 CheckSquare ChevronDown ChevronLeft ChevronRight
ChevronUp ChevronsUpDown Circle CircleAlert CircleDashed CircleDot ClipboardCheck Clock Code Coins Columns3
Compass Contrast Copy CornerDownLeft CornerDownRight Cpu Download Ellipsis ExternalLink Eye EyeOff FileArchive
FileText Folder FolderArchive FolderGit2 FolderOpen FolderPlus Forward Gauge GitBranch GitMerge GitPullRequest
Globe Hand Handshake History Home Hourglass House Image Images Inbox Info KeyRound Laptop Layers Link2 Link2Off
List ListChecks Loader2 LogIn LogOut Mail Maximize MessageSquare MessageSquarePlus MessagesSquare Mic Minus
Monitor Moon Mountain Network NotebookPen PackageOpen PanelLeft PanelRight PanelsTopLeft Paperclip PauseCircle
PauseOctagon PenLine Pencil PencilOff Pin Play Plug PlugZap Plus RefreshCw Repeat Replace RotateCcw RotateCw
Route Save Search Send Settings Settings2 Shield ShieldAlert ShieldCheck ShieldOff SlidersHorizontal Smartphone
Sparkles Square SquareCheck SmilePlus Star Sun Terminal TerminalSquare ThumbsDown ThumbsUp Timer Trash2 Unlink
Upload User UserMinus UserPlus Users Wallet Waypoints Wifi WifiOff Wrench X XCircle`;

const root = join(dirname(fileURLToPath(import.meta.url)), "../..");
const lucide = join(root, "site/node_modules/lucide-react");
const out = join(root, "mobile/shared/src/commonMain/kotlin/app/zerohead/mobile/icons/Lucide.kt");

const names = new Set(palette.split(/\s+/));
const mobile = join(root, "mobile");
for (const module of readdirSync(mobile, { withFileTypes: true })) {
  if (!module.isDirectory() || !["shared", "desktopApp", "androidApp"].includes(module.name)) continue;
  const src = join(mobile, module.name, "src");
  for (const file of readdirSync(src, { recursive: true })) {
    if (!file.endsWith(".kt")) continue;
    const text = readFileSync(join(src, file), "utf8");
    for (const [, name] of text.matchAll(/\bLucide\.([A-Z]\w*)/g)) names.add(name);
  }
}

// `export { default as AlertTriangle, default as TriangleAlert } from './icons/triangle-alert.js'`
const files = new Map();
for (const [, list, path] of readFileSync(join(lucide, "dist/esm/lucide-react.js"), "utf8").matchAll(/export \{([^}]*)\} from '(\.\/icons\/[^']+)'/g)) {
  for (const [, name] of list.matchAll(/default as (\w+)/g)) files.set(name, path);
}

const n = (value) => String(Math.round(Number(value) * 1000) / 1000);
const ellipse = (cx, cy, rx, ry) =>
  `M${n(cx - rx)} ${n(cy)}a${n(rx)} ${n(ry)} 0 1 0 ${n(2 * rx)} 0a${n(rx)} ${n(ry)} 0 1 0 ${n(-2 * rx)} 0z`;

function path([tag, a]) {
  const num = (key, other = 0) => Number(a[key] ?? other);
  switch (tag) {
    case "path":
      return a.d;
    case "circle":
      return ellipse(num("cx"), num("cy"), num("r"), num("r"));
    case "ellipse":
      return ellipse(num("cx"), num("cy"), num("rx"), num("ry"));
    case "line":
      return `M${a.x1} ${a.y1}L${a.x2} ${a.y2}`;
    case "polyline":
    case "polygon":
      return `M${a.points.trim().split(/[\s,]+/).reduce((all, v, i) => all + (i === 0 ? "" : i % 2 ? " " : "L") + v, "")}${tag === "polygon" ? "z" : ""}`;
    case "rect": {
      const [x, y, w, h] = [num("x"), num("y"), num("width"), num("height")];
      const r = Math.min(num("rx", a.ry ?? 0), w / 2, h / 2);
      return r === 0
        ? `M${n(x)} ${n(y)}h${n(w)}v${n(h)}h${n(-w)}z`
        : `M${n(x + r)} ${n(y)}h${n(w - 2 * r)}a${r} ${r} 0 0 1 ${r} ${r}v${n(h - 2 * r)}a${r} ${r} 0 0 1 ${-r} ${r}h${n(2 * r - w)}a${r} ${r} 0 0 1 ${-r} ${-r}v${n(2 * r - h)}a${r} ${r} 0 0 1 ${r} ${-r}z`;
    }
    default:
      throw new Error(`No drawing for <${tag}>`);
  }
}

const lines = [];
for (const name of [...names].sort()) {
  const file = files.get(name);
  if (!file) throw new Error(`${name} is not an icon of lucide-react`);
  const source = readFileSync(join(lucide, "dist/esm", file), "utf8");
  const node = /const __iconNode = (\[[\s\S]*?\]);\nconst /.exec(source)?.[1];
  if (!node) throw new Error(`No drawing in ${file}`);
  // A list of [tag, attributes], written by lucide's own build.
  const parts = new Function(`return ${node}`)();
  lines.push(`    val ${name}: ImageVector by lazy {\n        lucide(\n${parts.map((p) => `            "${path(p).replaceAll("$", "\\$")}",`).join("\n")}\n        )\n    }`);
}

const { version } = JSON.parse(readFileSync(join(lucide, "package.json"), "utf8"));
writeFileSync(
  out,
  `package app.zerohead.mobile.icons

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Generated by \`mobile/scripts/icons.mjs\` from lucide-react ${version} (ISC). Do not edit.
 */
@Suppress("unused", "LargeClass")
object Lucide {
${lines.join("\n\n")}
}
`,
);
console.log(`${lines.length} icons`);
