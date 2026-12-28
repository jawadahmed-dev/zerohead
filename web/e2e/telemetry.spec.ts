import { expect, test } from "@playwright/test";
import { answer, company, serveApp } from "./chatsSite";
import { assertScreenLayout, ensureScreenshotDirs, saveScreenshot, VIEWPORTS } from "./helpers";

/** The usage statistics notice and its card in Settings (`plan/54`), in the built app without a server. */
let site: Awaited<ReturnType<typeof serveApp>>;
test.beforeAll(async () => {
  site = await serveApp();
  ensureScreenshotDirs();
});
test.afterAll(() => site?.close());

for (const viewport of VIEWPORTS) {
  test(`the notice and the card on a ${viewport.name}`, async ({ browser }) => {
    const context = await browser.newContext({ viewport, serviceWorkers: "block" });
    const page = await context.newPage();
    const status = { enabled: true, notice: true };
    const computer = await answer(page, company());
    computer.level = 82;
    computer.rest = {
      "telemetry.status": () => status,
      "telemetry.update": (params) => {
        if (params.notice === "closed") status.notice = false;
        return status;
      },
      "telemetry.preview": () => ({ message: { install_id: "0f8fad5b-d9cb-469f-a165-70867728950e", version: "0.35.0", runs: 12 } }),
    };
    await page.goto(`${site.baseUrl}/settings/general#usage-statistics`);
    await expect(page.getByTestId("telemetry-notice")).toBeVisible();
    await page.getByTestId("telemetry-card").getByText("See what is sent").click();
    await expect(page.getByTestId("telemetry-message")).toContainText("install_id");
    await saveScreenshot(page, `telemetry-${viewport.name}.png`);
    await assertScreenLayout(page, "Usage statistics", viewport);
    await page.getByRole("button", { name: "OK" }).click();
    await expect(page.getByTestId("telemetry-notice")).toBeHidden();
    await context.close();
  });
}
