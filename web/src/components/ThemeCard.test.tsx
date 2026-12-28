import { afterEach, describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { ThemeCard } from "./ThemeCard";
import { THEME_KEY, setTheme } from "../lib/theme";

afterEach(() => {
  vi.restoreAllMocks();
  window.localStorage.clear();
  document.documentElement.removeAttribute("data-theme");
});

const button = (name: string) => screen.getByRole("button", { name });

describe("ThemeCard", () => {
  it("starts by following the system, and offers no choice of design", () => {
    render(<ThemeCard />);
    expect(screen.getByLabelText("Theme")).toHaveTextContent("System");
    expect(screen.getByRole("checkbox", { name: "Follow system" })).toBeChecked();
    expect(screen.queryByRole("button", { name: /Alpine|Classic/ })).toBeNull();
  });

  it("retains the active theme on return when storage is blocked", async () => {
    const user = userEvent.setup();
    setTheme("dark");
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => { throw new Error("blocked"); });
    const card = render(<ThemeCard />);
    await user.click(button("Use light theme"));
    card.unmount();
    render(<ThemeCard />);
    expect(button("Use dark theme")).toBeVisible();
  });

  it("switches modes with one button and can resume following the system", async () => {
    const user = userEvent.setup();
    setTheme("dark");
    render(<ThemeCard />);
    await user.click(button("Use light theme"));
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(localStorage.getItem(THEME_KEY)).toBe("light");
    await user.click(button("Use dark theme"));
    expect(document.documentElement.dataset.theme).toBe("dark");
    const follow = screen.getByRole("checkbox", { name: "Follow system" });
    expect(follow).not.toBeChecked();
    await user.click(follow);
    expect(follow).toBeChecked();
    expect(document.documentElement.dataset.theme).toBeUndefined();
    expect(localStorage.getItem(THEME_KEY)).toBeNull();
  });
});
