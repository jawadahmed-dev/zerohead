import fs from "node:fs";
import path from "node:path";
import { expect, test } from "@playwright/test";
import { createAgent, rpc, shareServer } from "./helpers";
import { FAKE_AGENT_BIN } from "./server";

/** The page of the desktop app after an update of the computer, with a real server that starts again. */
test("the desktop app shows a new zerohead by itself, and never while something is typed", async ({ browser }) => {
  const server = await shareServer(browser);
  // A page this small has to scroll, and shows no bar for it.
  const context = await browser.newContext({ viewport: { width: 900, height: 420 } });
  await context.addInitScript(() => {
    Object.defineProperty(window, "__ZEROHEAD_DESKTOP__", { value: { version: "0.1.4", platform: "windows" } });
  });
  const page = await context.newPage();
  page.setDefaultTimeout(20_000);
  /** The same app under another name, as each build has. */
  const publish = (name: string) => {
    const index = path.join(server.webDir, "index.html");
    const html = fs.readFileSync(index, "utf8");
    const old = /src="(\/assets\/[^"]+\.js)"/.exec(html)![1]!;
    fs.copyFileSync(path.join(server.webDir, old), path.join(server.webDir, "assets", name));
    fs.writeFileSync(index, html.replace(old, `/assets/${name}`));
  };
  const runs = (name: string) => page.locator(`script[type="module"][src="/assets/${name}"]`);
  try {
    const company_id = await server.enter(page, "Fieldnotes");
    for (const name of ["Ada", "Bo", "Cy", "Dee", "Eli", "Fay"]) await createAgent(page, { name, title: "Writer", command: FAKE_AGENT_BIN });
    const { team } = await rpc<{ team: { id: string } }>(page, "teams.create", { company_id, name: "Design" });
    const { agents } = await rpc<{ agents: { id: string }[] }>(page, "agents.list", { company_id });
    await rpc(page, "agents.update", { company_id, agent_id: agents[1]!.id, team_id: team.id });
    await page.goto(`${server.baseUrl}/agents`);
    await expect(page.locator(".side .team-box")).toHaveCSS("border-top-color", "rgba(0, 0, 0, 0)");
    const bars = await page.evaluate(() => {
      const all = [...document.querySelectorAll<HTMLElement>("*")].filter((el) => /auto|scroll/.test(getComputedStyle(el).overflowY) && el.scrollHeight > el.clientHeight + 1);
      return { scrolls: all.length, shown: all.filter((el) => getComputedStyle(el).scrollbarWidth !== "none").map((el) => el.className) };
    });
    expect(bars.scrolls).toBeGreaterThan(0);
    expect(bars.shown).toEqual([]);

    publish("index-second.js");
    await server.restart();
    await expect(runs("index-second.js")).toHaveCount(1, { timeout: 40_000 });
    await expect(page.getByText("A new version of zerohead is ready.")).toHaveCount(0);
    expect(await page.evaluate(async () => (await navigator.serviceWorker.getRegistrations()).length)).toBe(0);

    // One reload a minute at most, so that a broken update cannot go round.
    await page.evaluate(() => sessionStorage.clear());
    await page.goto(`${server.baseUrl}/tasks`);
    const box = page.getByRole("main").getByRole("combobox", { name: "New task" });
    await box.fill("Write to Marta");
    publish("index-third.js");
    await server.restart();
    await expect(page.getByRole("main")).toBeVisible();
    await page.waitForResponse((response) => response.url().includes("/?check="), { timeout: 40_000 });
    await expect(box).toHaveValue("Write to Marta");
    await box.fill("");
    await expect(runs("index-third.js")).toHaveCount(1, { timeout: 40_000 });
  } finally {
    await context.close();
    await server.stop();
    server.cleanup();
  }
});
