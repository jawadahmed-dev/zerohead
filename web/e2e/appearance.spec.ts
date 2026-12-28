import { expect, test } from "@playwright/test";
import {
  APPEARANCES,
  DARK_PAGES,
  LIGHT_PAGES,
  assertScreenLayout,
  ensureScreenshotDirs,
  openSection,
  rpc,
  saveScreenshot,
  setAppearance,
  watchPage,
  onlyCompany,
} from "./helpers";
import { FAKE_AGENT_BIN, startZeroheadServer } from "./server";

test("The one look shows live company work on a computer and a phone, in both themes", async ({ browser }) => {
  ensureScreenshotDirs();
  const server = await startZeroheadServer({
    env: { ZEROHEAD_FAKE_APPROVAL_TITLE: "Publish the release notes", ZEROHEAD_FAKE_COST_USD: "3.50" },
  });
  const desktop = { name: "desktop", width: 1440, height: 960, isPhone: false };
  const phone = { name: "phone", width: 390, height: 844, isPhone: true };
  const context = await browser.newContext({
    viewport: desktop,
    colorScheme: "light",
    reducedMotion: "reduce",
  });
  try {
    const page = await context.newPage();
    const watch = watchPage(page);
    watch.setAllowedHost(new URL(server.baseUrl).host);
    await page.goto(`${server.baseUrl}/pair#code=${server.pairingCode}`);
    await onlyCompany(page);
    await page.getByLabel("Company name").fill("Fieldnotes");
    await page.getByRole("button", { name: "Create company" }).click();
    await expect(page.getByRole("heading", { name: "All quiet." })).toBeVisible();

    const { companies } = await rpc<{ companies: { id: string }[] }>(page, "companies.list");
    const company_id = companies[0]!.id;
    await rpc(page, "budgets.set", { company_id, scope: "company", limit_e7: 100_000_000 });
    for (const [name, title, scenario, task] of [
      ["Mira", "Researcher", "spend", "Summarize feedback from the beta"],
      ["Ada", "Editor", "ask_approval", "Prepare the December release notes"],
      ["Eli", "Engineer", "hang", "Check the new onboarding flow"],
    ]) {
      const { agent } = await rpc<{ agent: { id: string } }>(page, "agents.create", {
        company_id,
        name,
        title,
        adapter: "claude_code",
        adapter_config: { command: FAKE_AGENT_BIN, env: { ZEROHEAD_FAKE_SCENARIO: scenario } },
      });
      await rpc(page, "tasks.create", { company_id, title: task, assignee_agent_id: agent.id });
    }

    // Whoever had Classic or Alpine gets the one look, and there is no choice of a design left.
    await page.evaluate(() => localStorage.setItem("zerohead.design", "alpine"));
    await page.goto(`${server.baseUrl}/settings/general`);
    await expect(page.getByRole("group", { name: "Theme" })).toBeVisible();
    await expect(page.locator("html")).toHaveAttribute("data-design", "camp");
    await expect(page.locator("#appearance")).not.toContainText(/alpine|classic|design/i);

    // Changing the theme moves nothing on the page.
    await page.evaluate(() => document.fonts.ready);
    const places = () => page.locator(".side a, .side button, #appearance [role=group] button").evaluateAll(
      (elements) => elements.map((el) => {
        const { x, y, height } = el.getBoundingClientRect();
        return [x, y, height].map(Math.round);
      }),
    );
    // The button names the other theme, and its words end at the same edge.
    const before = await places();
    await page.getByRole("button", { name: "Use dark theme" }).click();
    await expect(page.locator("body")).toHaveCSS("background-color", DARK_PAGES);
    const after = await places();
    expect(after.slice(0, -1)).toEqual(before.slice(0, -1));
    expect(after.at(-1)!.slice(1)).toEqual(before.at(-1)!.slice(1));

    for (const look of APPEARANCES) {
      await setAppearance(page, look);
      for (const viewport of [desktop, phone]) {
        await page.setViewportSize(viewport);
        await page.goto(server.baseUrl);
        await expect(page.locator("body")).toHaveCSS("background-color", look.theme === "dark" ? DARK_PAGES : LIGHT_PAGES);
        await expect(page.getByRole("region", { name: "What needs you" })).toContainText("Publish the release notes");
        await expect(page.getByRole("region", { name: "Working now" })).toContainText("Check the new onboarding flow");
        await expect(page.getByRole("region", { name: "Finished today" })).toContainText("Summarize feedback");
        await expect(page.getByRole("list", { name: "Your team now" }).getByRole("listitem")).toHaveCount(3);
        // The sun is up while something needs him, and the artwork of the landscape is there.
        await expect(page.locator(".scene")).toHaveAttribute("data-sun", "true");
        expect(await page.locator(".scene-art").first().evaluate((el) => getComputedStyle(el).backgroundImage)).toContain("ridge-quiet");
        if (!viewport.isPhone) {
          const spent = page.getByRole("link", { name: /^Spent this month/ });
          await expect(spent).toContainText("$3.52 of $10.00");
          await expect(spent.getByRole("progressbar", { name: "Company budget used" })).toHaveJSProperty("value", 35);
        }
        await page.evaluate(() => document.fonts.ready);
        if (viewport.isPhone) await expect(page.getByLabel("Assign task to")).toHaveCSS("font-size", "16px");
        await assertScreenLayout(page, `look-${viewport.name}-${look.theme}`, viewport, { targetWidth: true });
        await saveScreenshot(page, `look-today-${viewport.name}-${look.theme}.png`);
      }
    }

    // An icon takes the colour of its button in the dark.
    await page.setViewportSize(desktop);
    await openSection(page, false, "Tasks");
    await expect(page.getByRole("main")).toContainText("Prepare the December release notes");
    const create = page.getByRole("button", { name: "New task", exact: true });
    await expect(create.locator("svg")).toHaveCSS("stroke", await create.evaluate((el) => getComputedStyle(el).color));
    await page.screenshot({ path: "e2e/screenshots/look-tasks-dark.png", animations: "disabled" });
    watch.assertClean();
  } finally {
    await context.close();
    await server.stop();
    server.cleanup();
  }
});
