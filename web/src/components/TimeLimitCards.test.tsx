import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import { TIME_LIMIT_API_LEVEL } from "../api/serverInfo";
import type { InstanceSettings } from "../api/types";
import { renderInShell, type RpcHandlers } from "../test/harness";
import { ContinueByItselfCard, RunMinutesCard } from "./TimeLimitCards";

const SETTINGS: InstanceSettings = {
  max_runs: 2,
  default_max_runs: 2,
  min_max_runs: 1,
  max_max_runs: 64,
  max_runs_source: "default",
  runs_per_hour: 12,
  default_runs_per_hour: 12,
  min_runs_per_hour: 1,
  max_runs_per_hour: 240,
  runs_per_hour_source: "default",
  run_minutes: 30,
  default_run_minutes: 30,
  min_run_minutes: 5,
  max_run_minutes: 240,
  run_minutes_source: "default",
  continue_after_time_limit: true,
  time_zone: "UTC",
  automatic_time_zone: "UTC",
  time_zone_source: "automatic",
};

const cards = (handlers: RpcHandlers = {}, serverApiLevel = TIME_LIMIT_API_LEVEL) =>
  renderInShell({
    entry: "/",
    routes: [
      {
        index: true,
        element: (
          <>
            <RunMinutesCard />
            <ContinueByItselfCard />
          </>
        ),
      },
    ],
    handlers: {
      "instance.settings": () => ({ settings: SETTINGS }),
      "instance.update_settings": (params) => ({ settings: { ...SETTINGS, ...params } }),
      ...handlers,
    },
    serverApiLevel,
  });

afterEach(() => {
  cleanup();
  window.localStorage.clear();
});

describe("Settings → General, the time of one run", () => {
  it("stays hidden on a computer below its API level", async () => {
    const { calls } = await cards({}, TIME_LIMIT_API_LEVEL - 1);
    await waitFor(() => expect(calls.some((call) => call.method === "agents.list")).toBe(true));
    expect(screen.queryByTestId("time-limit-card")).toBeNull();
    expect(screen.queryByRole("switch")).toBeNull();
  });

  it("checks the range, then saves only the minutes", async () => {
    const user = userEvent.setup();
    const { calls } = await cards();
    expect(await screen.findByTestId("time-limit-value")).toHaveTextContent("30 minutes");
    fireEvent.click(await screen.findByRole("button", { name: "Change Time limit of one run" }));
    const input = screen.getByLabelText("Minutes one run may take");
    await user.clear(input);
    await user.type(input, "4");
    await user.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter a whole number from 5 to 240.");
    await user.clear(input);
    await user.type(input, "60");
    await user.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.getByTestId("time-limit-value")).toHaveTextContent("60 minutes"));
    const updates = calls.filter((call) => call.method === "instance.update_settings");
    expect(updates.map((call) => call.params)).toEqual([{ run_minutes: 60 }]);
  });

  it("says that the server was started with a limit, and still switches the other setting", async () => {
    const user = userEvent.setup();
    const { calls } = await cards({
      "instance.settings": () => ({ settings: { ...SETTINGS, run_minutes: 2, run_minutes_source: "env" } }),
    });
    expect(await screen.findByTestId("time-limit-override")).toHaveTextContent("ZEROHEAD_RUN_TIMEOUT_S");
    const by = screen.getByRole("switch", { name: "Continue by itself when time runs out" });
    expect(by).toBeChecked();
    await user.click(by);
    await waitFor(() => expect(by).not.toBeChecked());
    expect(screen.getByText(/^Off: when a task runs out of time, you are asked/)).toBeInTheDocument();
    const updates = calls.filter((call) => call.method === "instance.update_settings");
    expect(updates.map((call) => call.params)).toEqual([{ continue_after_time_limit: false }]);
  });
});
