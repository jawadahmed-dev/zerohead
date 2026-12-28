import { describe, expect, it } from "vitest";
import type { AdapterCooldown, FallbackTarget, Run } from "../api/types";
import {
  activeCooldownFor,
  effectiveFallbackChain,
  fallbackTargetLabel,
  formatCooldownReason,
  formatFallbackRunSentence,
  formatTaskOverrideRunSentence,
  isHarnessAdapter,
  isPaidFallbackTarget,
  isSubscriptionAdapter,
  summarizeAgentFallback,
} from "./fallback";

const codex: FallbackTarget = { adapter: "codex", model: "gpt-6", effort: "high" };
const pi: FallbackTarget = { adapter: "pi", provider: "openrouter", model: "openai/gpt-6" };

// The app warns before a fallback that costs money for each token, so it must know every one.
describe("isPaidFallbackTarget", () => {
  it.each<[FallbackTarget, boolean]>([
    [pi, true],
    [{ adapter: "pi", model: " openrouter/openai/gpt-6 " }, true],
    [{ adapter: "pi", provider: "anthropic", model: "claude" }, false],
    [{ adapter: "pi" }, false],
    [{ adapter: "opencode", model: "openrouter/openai/gpt-6" }, true],
    [{ adapter: "opencode", model: "anthropic/claude" }, false],
    [{ adapter: "opencode", provider: "openrouter", model: "x" }, false],
    [codex, false],
    [{ adapter: "codex", model: "openrouter/x/y" }, false],
  ])("%j: %s", (target, paid) => expect(isPaidFallbackTarget(target)).toBe(paid));
});

it("tells a subscription from a tool and from what is no tool", () => {
  expect((["claude_code", "codex", "cursor", "antigravity"] as const).every(isSubscriptionAdapter)).toBe(true);
  expect((["pi", "opencode", "http", "process"] as const).some(isSubscriptionAdapter)).toBe(false);
  expect([isHarnessAdapter("pi"), isHarnessAdapter("http"), isHarnessAdapter("process")]).toEqual([true, false, false]);
});

it("names a target with its model and level", () => {
  expect(fallbackTargetLabel(codex)).toBe("Codex (gpt-6 · high)");
  expect(fallbackTargetLabel({ adapter: "codex", effort: " low " })).toBe("Codex (low)");
  expect(fallbackTargetLabel({ adapter: "codex", model: "  " })).toBe("Codex");
  expect(fallbackTargetLabel(pi)).toBe("OpenRouter (openai/gpt-6)");
  expect(fallbackTargetLabel({ ...pi, model: "openrouter/a/b", effort: "max" })).toBe("OpenRouter (a/b · max)");
  expect(fallbackTargetLabel({ adapter: "pi", provider: "openrouter" })).toBe("OpenRouter (default)");
});

describe("which fallbacks an agent has", () => {
  const company = [codex];
  it.each([
    ["off keeps nothing, not even its own", { fallback_mode: "off", fallback_chain: [pi] }, [], "Off"],
    ["custom is its own", { fallback_mode: "custom", fallback_chain: [pi] }, [pi], "OpenRouter (openai/gpt-6)"],
    ["custom can be empty", { fallback_mode: "custom", fallback_chain: [] }, [], "None"],
    ["its own list counts without a mode", { fallback_chain: [pi, codex] }, [pi, codex], "OpenRouter (openai/gpt-6) → Codex (gpt-6 · high)"],
    ["else the company's", { fallback_mode: "inherit" }, company, "Follows company default (Codex (gpt-6 · high))"],
    ["else the company's", { fallback_chain: [] }, company, "Follows company default (Codex (gpt-6 · high))"],
  ] as const)("%s", (_name, agent, chain, words) => {
    expect(effectiveFallbackChain(agent as never, company)).toEqual(chain);
    expect(summarizeAgentFallback(agent as never, company)).toBe(words);
  });

  it("says when the company has none, and hands out a copy", () => {
    expect(summarizeAgentFallback({}, [])).toBe("Follows company default (none)");
    effectiveFallbackChain({}, company).push(pi);
    expect(company).toEqual([codex]);
  });
});

describe("what a run ran on", () => {
  const run = { effective_adapter: "codex", effective_model: "gpt-6", fallback_reason: "usage_window" } as Run;

  it("says why the first tool did not run it", () => {
    expect(formatFallbackRunSentence(run, "claude_code")).toBe(
      "Ran on Codex (gpt-6) instead of Claude Code because Claude Code's usage window was full.",
    );
    expect(formatFallbackRunSentence({ ...run, fallback_reason: "auth_expired" }, "claude_code")).toMatch(/because Claude Code was signed out\.$/);
    expect(formatFallbackRunSentence({ ...run, fallback_reason: "quota_overloaded" })).toMatch(/because its primary tool was rate-limited\.$/);
  });

  it("says nothing for a run that was no fallback", () => {
    expect(formatFallbackRunSentence({ ...run, model_source: "fallback" })).not.toBeNull();
    expect(formatFallbackRunSentence({ ...run, model_source: "task_override" })).toBeNull();
    expect(formatFallbackRunSentence({ ...run, fallback_reason: undefined })).toBeNull();
    expect(formatFallbackRunSentence({ ...run, effective_adapter: undefined })).toBeNull();
  });

  it("says when a task chose its own model", () => {
    const own = { ...run, fallback_reason: undefined, model_source: "task_override", effective_effort: "low" } as Run;
    expect(formatTaskOverrideRunSentence(own, "claude_code")).toBe(
      "Ran on Codex (gpt-6 · low) from the task's override instead of Claude Code.",
    );
    expect(formatTaskOverrideRunSentence({ ...own, effective_adapter: undefined }, "cursor")).toMatch(/^Ran on Cursor \(gpt-6/);
    expect(formatTaskOverrideRunSentence({ ...own, model_source: "fallback" }, "cursor")).toBeNull();
  });
});

describe("activeCooldownFor", () => {
  const NOW = 1_000;
  const cooldown = (over: Partial<AdapterCooldown>) =>
    ({ adapter: "codex", model_key: "", until_at: NOW + 1, reason: "usage_window", ...over }) as AdapterCooldown;

  it("covers the whole tool, or one model whatever its case", () => {
    const tool = cooldown({});
    const model = cooldown({ model_key: "gpt-6" });
    expect(activeCooldownFor([tool], "codex", "anything", NOW)).toBe(tool);
    expect(activeCooldownFor([model], "codex", " GPT-6 ", NOW)).toBe(model);
    expect(activeCooldownFor([model], "codex", "gpt-5", NOW)).toBeNull();
    expect(activeCooldownFor([model], "codex", null, NOW)).toBeNull();
    expect(activeCooldownFor([tool], "cursor", null, NOW)).toBeNull();
  });

  it("is over at its end, and is the one that lasts longest", () => {
    expect(activeCooldownFor([cooldown({ until_at: NOW })], "codex", null, NOW)).toBeNull();
    const long = cooldown({ until_at: NOW + 9 });
    expect(activeCooldownFor([cooldown({}), long, cooldown({ until_at: NOW + 5 })], "codex", null, NOW)).toBe(long);
  });

  it("says each reason", () => {
    expect((["auth_expired", "quota_overloaded", "usage_window"] as const).map(formatCooldownReason)).toEqual([
      "Signed out",
      "Rate-limited",
      "Usage window full",
    ]);
  });
});
