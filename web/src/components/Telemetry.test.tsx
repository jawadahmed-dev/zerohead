import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { TELEMETRY_API_LEVEL } from "../api/serverInfo";
import type { TelemetryStatus } from "../api/types";
import { renderInShell } from "../test/harness";
import { TelemetryCard } from "./TelemetryCard";

const ID = "0f8fad5b-d9cb-469f-a165-70867728950e";

/** The computer's side, as `crates/server/src/telemetry.rs` answers. */
async function mount(start: Partial<TelemetryStatus> = {}, level = TELEMETRY_API_LEVEL) {
  let status: TelemetryStatus = { enabled: true, notice: true, ...start };
  const { calls } = await renderInShell({
    entry: "/",
    routes: [{ index: true, element: <TelemetryCard /> }],
    serverApiLevel: level,
    handlers: {
      "telemetry.status": () => status,
      "telemetry.update": (params) => {
        if (typeof params.enabled === "boolean") status = { ...status, enabled: params.enabled, notice: false };
        if (params.notice === "closed") status = { ...status, notice: false };
        return status;
      },
      "telemetry.preview": () => ({ message: { install_id: ID, runs: 3 } }),
    },
  });
  return { calls, updates: () => calls.filter((call) => call.method === "telemetry.update").map((call) => call.params) };
}

afterEach(cleanup);

describe("usage statistics", () => {
  it("shows the notice, says once that it was shown, and OK closes it", async () => {
    const { updates } = await mount();
    const notice = await screen.findByTestId("telemetry-notice");
    expect(notice).toHaveTextContent("never your names, messages or files");
    await waitFor(() => expect(updates()).toEqual([{ notice: "shown" }]));
    expect(notice).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "OK" }));
    await waitFor(() => expect(screen.queryByTestId("telemetry-notice")).toBeNull());
    expect(updates()).toEqual([{ notice: "shown" }, { notice: "closed" }]);
  });

  it("is not reported from a tab in the background", async () => {
    const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
    const { updates } = await mount();
    await screen.findByTestId("telemetry-notice");
    expect(updates()).toEqual([]);
    visibility.mockRestore();
    document.dispatchEvent(new Event("visibilitychange"));
    await waitFor(() => expect(updates()).toEqual([{ notice: "shown" }]));
  });

  it("Turn off in the notice turns it off", async () => {
    await mount();
    await userEvent.click(await screen.findByRole("button", { name: "Turn off" }));
    await waitFor(() => expect(screen.queryByTestId("telemetry-notice")).toBeNull());
    expect(screen.getByRole("switch", { name: "Send usage statistics" })).not.toBeChecked();
    expect(screen.queryByText("See what is sent")).toBeNull();
  });

  it("shows the exact message in Settings, and asks for it only then", async () => {
    const { calls } = await mount({ notice: false });
    const open = await screen.findByText("See what is sent");
    expect(calls.some((call) => call.method === "telemetry.preview")).toBe(false);
    await userEvent.click(open);
    expect(await screen.findByTestId("telemetry-message")).toHaveTextContent(ID);
  });

  it("says why a computer sends nothing", async () => {
    await mount({ notice: false, why_not: "This zerohead was built from source, so it sends nothing." });
    expect(await screen.findByText(/built from source/)).toBeInTheDocument();
  });

  it("asks nothing of an older computer", async () => {
    const { calls } = await mount({}, TELEMETRY_API_LEVEL - 1);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(screen.queryByTestId("telemetry-card")).toBeNull();
    expect(calls.some((call) => call.method.startsWith("telemetry."))).toBe(false);
  });
});
