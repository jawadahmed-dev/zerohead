import { fireEvent, screen, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it } from "vitest";
import { REMOTE_SETTINGS_API_LEVEL } from "../../api/serverInfo";
import { ChatBridgeCard } from "../../components/ChatBridgeCard";
import { ComposioCard } from "../../components/ComposioCard";
import { ConcurrencyCard } from "../../components/ConcurrencyCard";
import { OpenRouterCard } from "../../components/OpenRouterCard";
import { UpdatesCard } from "../../components/UpdatesCard";
import { CONNECT_STATUS, mountHosted, SERVER_INFO, type Responder } from "../../test/hostedHarness";
import { BrowserCard } from "./BrowserCard";

/** The hosted app on a computer of today: what only the computer's own app could change before. */
async function mount(card: ReactNode, respond: Responder, level = REMOTE_SETTINGS_API_LEVEL) {
  const view = mountHosted(card, {
    respond: (method, params) =>
      method === "connect.status"
        ? { status: CONNECT_STATUS, server: { ...SERVER_INFO, api_level: level } }
        : respond(method, params),
  });
  await view.open();
  const sent = (method: string) => view.calls.filter((call) => call.method === method).map((call) => call.params);
  return { ...view, sent };
}

afterEach(() => window.localStorage.clear());

describe("settings of the computer, changed from a paired device at level 80", () => {
  it("saves how many runs go at once", async () => {
    let max = 2;
    const { sent } = await mount(<ConcurrencyCard />, (method, params) => {
      if (method === "instance.update_settings") max = Number(params.max_runs);
      return method.startsWith("instance.")
        ? { settings: { max_runs: max, max_runs_source: "setting", runs_per_hour: 12, runs_per_hour_source: "default" } }
        : undefined;
    });
    fireEvent.click(await screen.findByRole("button", { name: "Change Runs at once" }));
    fireEvent.change(screen.getByLabelText("Maximum concurrent runs"), { target: { value: "5" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(sent("instance.update_settings")).toEqual([{ max_runs: 5 }]));
    expect(screen.queryByTestId("concurrency-remote")).toBeNull();
  });

  it("updates zerohead", async () => {
    const status = {
      mode: "notify", running: "0.33.2", available: "0.34.0", result: "0.34.0 is available.",
      phase: { state: "idle" }, runs_going: 0, can_update: true,
    };
    await mount(<UpdatesCard />, (method) => (method.startsWith("update.") ? status : undefined));
    expect(await screen.findByRole("button", { name: "Update now" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Check now" })).toBeEnabled();
    expect(screen.queryByText(/Do this on the computer itself/)).toBeNull();
  });

  it.each([
    ["OpenRouter", <OpenRouterCard key="o" />, "openrouter.status"],
    ["Composio", <ComposioCard key="c" />, "composio.status"],
  ])("tests and removes the %s key", async (_, card, statusMethod) => {
    await mount(card, (method) =>
      method === statusMethod ? { key: { set: true }, verified_at: 1_700_000_000_000 } : undefined,
    );
    expect(await screen.findByRole("button", { name: /Test key/ })).toBeEnabled();
    expect(screen.getByRole("button", { name: /Remove key/ })).toBeEnabled();
    expect(screen.queryByText(/Do this on the computer itself/)).toBeNull();
  });

  it("sets up the chat bridge", async () => {
    const { sent } = await mount(<ChatBridgeCard />, (method) =>
      method.startsWith("chat.") ? { channels: [] } : method === "companies.list" ? { companies: [] } : undefined,
    );
    fireEvent.change(await screen.findByLabelText("Telegram bot token"), { target: { value: "123456:MADE-UP" } });
    fireEvent.click(screen.getByRole("button", { name: /Save & verify credentials/i }));
    await waitFor(() => expect(sent("chat.configure")).toHaveLength(1));
    expect(screen.queryByTestId("chat-bridge-remote-readonly")).toBeNull();
    expect(await screen.findByText("Credentials verified and sealed on the computer.")).toBeInTheDocument();
  });

  it("changes the browser's program, and not on an older computer", async () => {
    const respond: Responder = (method) =>
      method === "browser.status"
        ? {
            status: "ok",
            ready: true,
            message: "Google Chrome 131.0 detected.",
            binary: { path: "/usr/bin/google-chrome", kind: "chrome", source: "path", executable: true },
            warnings: [],
            profiles: [],
            config: { max_concurrent_pages: 4, idle_shutdown_secs: 600, updated_at: 1 },
            active_sessions: [],
          }
        : undefined;
    const older = await mount(<BrowserCard />, respond, REMOTE_SETTINGS_API_LEVEL - 1);
    expect(await screen.findByLabelText("Chromium binary path")).toBeDisabled();
    older.unmount();
    const { sent } = await mount(<BrowserCard />, respond);
    fireEvent.change(await screen.findByLabelText("Chromium binary path"), { target: { value: "/opt/chrome" } });
    fireEvent.click(screen.getByRole("button", { name: "Save runtime settings" }));
    await waitFor(() => expect(sent("browser.config_set")[0]).toMatchObject({ binary_path: "/opt/chrome" }));
  });
});
