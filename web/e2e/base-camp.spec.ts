import { expect, test } from "@playwright/test";
import {
  APPEARANCES,
  DARK_PAGES,
  LIGHT_PAGES,
  VIEWPORTS,
  assertScreenLayout,
  createAgent,
  ensureScreenshotDirs,
  openSection,
  rpc,
  saveScreenshot,
  setAppearance,
  shareServer,
  watchPage,
} from "./helpers";
import { FAKE_AGENT_BIN } from "./server";

/** The one app (`plan/56`): Today, Tasks, Library and Settings with a real server, on a phone and a computer, light and dark. */
let server: Awaited<ReturnType<typeof shareServer>>;
test.beforeAll(async ({ browser }) => {
  ensureScreenshotDirs();
  server = await shareServer(browser, {
    fakeScenario: "ask_approval",
    env: { ZEROHEAD_FAKE_APPROVAL_TITLE: "Send the offer to Marta" },
  });
});
test.afterAll(async () => {
  await server?.stop();
  server?.cleanup();
});

for (const viewport of VIEWPORTS) {
  test(`Today, Tasks, Library and Settings on a ${viewport.name}`, async ({ browser }) => {
    const { isPhone } = viewport;
    const context = await browser.newContext({ viewport, reducedMotion: "reduce" });
    const page = await context.newPage();
    const watch = watchPage(page);
    watch.setAllowedHost(new URL(server.baseUrl).host);
    const main = page.getByRole("main");
    /** Both themes of the screen that is open, each measured. */
    const look = async (name: string) => {
      for (const appearance of APPEARANCES) {
        await setAppearance(page, appearance);
        await page.reload();
        await expect(page.locator("body")).toHaveCSS("background-color", appearance.theme === "dark" ? DARK_PAGES : LIGHT_PAGES);
        await expect(main.getByRole("heading", { level: 1 })).toBeVisible();
        await page.waitForLoadState("networkidle");
        await assertScreenLayout(page, `${name}-${appearance.theme}`, viewport, { targetWidth: true });
        await saveScreenshot(page, `camp-${name}-${viewport.name}-${appearance.theme}.png`);
      }
    };
    try {
      const company_id = await server.enter(page, `Fieldnotes ${viewport.name}`);
      const ada = await createAgent(page, { name: "Ada", title: "Sales", command: FAKE_AGENT_BIN });
      await createAgent(page, { name: "Bo", title: "Research", command: FAKE_AGENT_BIN });
      await rpc(page, "routines.create", {
        company_id,
        title: "Morning inbox check",
        instructions: "Read new support email.",
        agent_id: ada,
        schedule: { kind: "daily", at: "09:00" },
        time_zone: "UTC",
      });
      await rpc(page, "memory.write", { company_id, path: "knowledge/prices.md", content: "# Price list\n\nThe large one is 40 euros.\n" });

      // ---- Today: no box for new work, and what a teammate asks comes here ----
      await openSection(page, isPhone, "Today");
      await expect(main.getByLabel("New task", { exact: true })).toHaveCount(0);
      await rpc(page, "tasks.create", { company_id, title: "Write to Marta about the offer", assignee_agent_id: ada });
      const needs = main.getByRole("region", { name: "What needs you" });
      await expect(needs).toContainText("Ada asks: Send the offer to Marta.", { timeout: 30_000 });
      await expect(main.getByRole("heading", { level: 1 })).toHaveText("One thing needs you.");
      await expect(page.getByTestId(isPhone ? "needs-count-mobile" : "needs-count-desktop")).toHaveText("1");
      await expect(main.getByRole("list", { name: "Your team now" }).getByRole("listitem")).toHaveCount(2);
      await look("today");

      // ---- Tasks: Now by what each needs, and the week ----
      await rpc(page, "tasks.create", { company_id, title: "Order the stickers" });
      await openSection(page, isPhone, "Tasks");
      await expect(main.getByRole("heading", { level: 1 })).toHaveText("Tasks");
      await expect(main.getByRole("region", { name: /^Needs you/ })).toContainText("Write to Marta about the offer");
      await expect(main.getByRole("region", { name: "Next" })).toContainText("Order the stickers");
      await look("tasks-now");
      await main.getByRole("link", { name: "Every week" }).click();
      await expect(page).toHaveURL(/view=week/);
      const days = main.getByRole("list", { name: "The next seven days" }).locator(":scope > li");
      await expect(days).toHaveCount(7);
      await expect(days.nth(1).getByRole("link", { name: /Morning inbox check/ })).toBeVisible();
      await expect(main.getByRole("region", { name: "Next up" })).toContainText("Every day at 09:00");
      await look("tasks-week");
      // Do it now asks first, and Go back makes nothing.
      await main.getByRole("button", { name: "Do it now: Morning inbox check" }).click();
      await expect(page.getByRole("dialog", { name: "Give Ada this task now?" }).getByRole("button", { name: "Go back" })).toBeFocused();
      await page.keyboard.press("Enter");
      await expect(page.getByRole("dialog")).toHaveCount(0);
      const { tasks } = await rpc<{ tasks: { title: string }[] }>(page, "tasks.list", { company_id });
      expect(tasks.map((task) => task.title).sort()).toEqual(["Order the stickers", "Write to Marta about the offer"]);

      // ---- Library: everything, found by its words, and its parts ----
      await openSection(page, isPhone, "Library");
      const card = main.getByRole("link", { name: /Price list/ });
      await expect(card).toContainText("You");
      await look("library");
      await main.getByLabel("Search everything").fill("euros");
      await expect(card).toContainText("euros");
      await main.getByLabel("Search everything").fill("nothing like it");
      await expect(main.getByText("Nothing here matches.")).toBeVisible();
      const tabs = page.getByRole("navigation", { name: "Library" });
      for (const [tab, address] of [["Pages", /\/memory$/], ["Pictures", /\/media\?type=image$/], ["Skills", /\/skills$/]] as const) {
        await tabs.getByRole("link", { name: tab, exact: true }).click();
        await expect(page).toHaveURL(address);
        await expect(tabs.getByRole("link", { name: tab, exact: true })).toHaveAttribute("aria-current", "page");
      }

      // ---- Settings: a rule is one line with its switch, and the search leads to it ----
      await openSection(page, isPhone, "Settings");
      await page.getByRole("navigation", { name: "Settings sections" }).getByRole("link", { name: /^Your team’s rules/ }).click();
      const outside = main.getByRole("switch", { name: "Ask me before outside tool calls" });
      await expect(outside).toBeChecked();
      await look("settings-rules");
      const find = main.getByRole("searchbox", { name: "Search settings" });
      await find.fill("dark");
      await expect(main.getByRole("status")).toHaveText("1 setting");
      await find.fill("no such thing");
      await expect(main.getByText("No setting matches “no such thing”.")).toBeVisible();
      await find.fill("parallel");
      await main.getByRole("link", { name: /^Runs at once/ }).click();
      await expect(page).toHaveURL(/\/settings\/general#concurrency$/);
      await expect(find).toHaveValue("");
      await expect(page.getByTestId("concurrency-card")).toBeInViewport();
      await look("settings-general");
      watch.assertClean();
    } finally {
      await context.close();
    }
  });
}
