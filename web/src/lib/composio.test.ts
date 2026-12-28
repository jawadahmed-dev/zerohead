import { describe, expect, it } from "vitest";
import {
  describeAccountStatus,
  describeComposioImport,
  describeMonthlyCalls,
  hasNewerVersion,
  isSameApp,
  sortToolsReadOnlyFirst,
  toolkitNeedsApiKey,
} from "./composio";

describe("composio helpers", () => {
  it("describes each account status in plain words", () => {
    expect(describeAccountStatus("active")).toBe("Connected");
    expect(describeAccountStatus("pending")).toBe("Waiting for sign-in");
    expect(describeAccountStatus("expired")).toBe("Sign-in expired");
    expect(describeAccountStatus("failed")).toBe("Sign-in not finished");
    expect(describeAccountStatus("disconnected")).toBe("Disconnected");
  });

  it("detects when a newer pinned version is available", () => {
    expect(hasNewerVersion("20260101_00", "20260201_00")).toBe(true);
    expect(hasNewerVersion("20260101_00", "20260101_00")).toBe(false);
    expect(hasNewerVersion("20260101_00", null)).toBe(false);
    expect(hasNewerVersion("20260101_00", undefined)).toBe(false);
  });

  it("offers no update to a version that is blank or the same", () => {
    expect([hasNewerVersion("1", " "), hasNewerVersion(" 1", "1 ")]).toEqual([false, false]);
  });

  it("asks for a key only where Composio cannot sign in and the app takes one", () => {
    const needs = (auth_schemes: string[], managed_auth_schemes: string[] = []) =>
      toolkitNeedsApiKey({ slug: "x", name: "X", description: "", auth_schemes, managed_auth_schemes, featured: false });
    expect(needs(["API_KEY", "OAUTH2"], ["OAUTH2"])).toBe(false);
    expect(needs(["api_key", "OAUTH1"], ["oauth1"])).toBe(false);
    expect(needs(["OAUTH2", "api_key"], ["BASIC"])).toBe(true);
    expect(needs(["OAUTH2"])).toBe(false);
  });

  it("lists what only reads first, then by name", () => {
    const tool = (name: string, read_only: boolean) => ({ name, read_only }) as never;
    const tools = [tool("send", false), tool("list", true), tool("add", false), tool("get", true)];
    expect(sortToolsReadOnlyFirst(tools).map((t) => t.name)).toEqual(["get", "list", "add", "send"]);
  });

  it("says what an import did", () => {
    const says = (imported: string[], expired: number, skipped?: number) =>
      describeComposioImport({ imported: imported.map((name) => ({ name })), expired: Array(expired).fill({}), skipped } as never);
    expect(says(["Gmail", "Slack"], 1, 2)).toBe("Imported 2: Gmail, Slack (2 skipped).");
    expect(says(["Gmail"], 0)).toBe("Imported 1: Gmail.");
    expect(says([], 2)).toBe("Marked 2 vanished or revoked account(s) expired.");
    expect(says([], 0, 3)).toBe("No new active accounts imported (3 skipped).");
    expect(says([], 0, 0)).toBe("No new active accounts found in your Composio project.");
  });

  it("knows an app zerohead signs in to by itself", () => {
    expect([isSameApp("linear", "linear"), isSameApp("linear_mcp", "linear"), isSameApp("linear2", "linear")]).toEqual([true, true, false]);
  });

  it("formats monthly Composio call counts cleanly", () => {
    expect(describeMonthlyCalls(0)).toBe("No Composio calls this month");
    expect(describeMonthlyCalls(1)).toBe("1 Composio call this month");
    expect(describeMonthlyCalls(42)).toBe("42 Composio calls this month");
  });

  it("identifies API-key toolkits vs OAuth toolkits", () => {
    expect(
      toolkitNeedsApiKey({
        slug: "gmail",
        name: "Gmail",
        description: "",
        auth_schemes: ["OAUTH2"],
        managed_auth_schemes: ["OAUTH2"],
        featured: true,
      }),
    ).toBe(false);
    expect(
      toolkitNeedsApiKey({
        slug: "serpapi",
        name: "SerpApi",
        description: "",
        auth_schemes: ["API_KEY"],
        managed_auth_schemes: [],
        featured: false,
      }),
    ).toBe(true);
  });
});
