// Write AppMarks.kt, the marks of the approved apps, from simple-icons 9.21.0 (CC0). Later versions
// left out several of these marks. Calendly and Google Tasks come from 11.15.0.
//
//   npm pack simple-icons@9.21.0 && npm pack simple-icons@11.15.0   (unpack each into a folder)
//   node mobile/scripts/app-marks.mjs <folder of 9.21.0>/package <folder of 11.15.0>/package
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "../..");
const sources = process.argv.slice(2);
const list = readFileSync(join(root, "crates/connectors/src/composio_apps.rs"), "utf8");
const slugs = [...list.matchAll(/^    app\("([a-z_]+)"/gm)].map((match) => match[1]);
const named = {
  outlook: "microsoftoutlook",
  microsoft_teams: "microsoftteams",
  discordbot: "discord",
  one_drive: "microsoftonedrive",
  excel: "microsoftexcel",
  share_point: "microsoftsharepoint",
  google_analytics: "googleanalytics",
  google_search_console: "googlesearchconsole",
};
const lines = [];
const without = [];
for (const slug of slugs) {
  const file = sources.map((folder) => join(folder, "icons", `${named[slug] ?? slug}.svg`)).find((path) => existsSync(path));
  if (!file) { without.push(slug); continue; }
  lines.push(`    "${slug}" to "${readFileSync(file, "utf8").match(/ d="([^"]+)"/)[1]}",`);
}
writeFileSync(
  join(root, "mobile/shared/src/commonMain/kotlin/app/zerohead/mobile/icons/AppMarks.kt"),
  `package app.zerohead.mobile.icons

// Written by mobile/scripts/app-marks.mjs from simple-icons (CC0). The marks belong to their owners
// and only say which app is meant. An app without one shows its first letter.
internal val APP_MARKS: Map<String, String> = mapOf(
${lines.join("\n")}
)
`,
);
console.log(`${lines.length} marks, none for ${without.join(", ")}`);
