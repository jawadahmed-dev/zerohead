import { readStorage, writeStorage } from "../api/storage";

/**
 * The look and the theme the owner picked in Settings, kept in this browser. "system" follows the
 * system's light or dark setting. They are data-design and data-theme on <html>, which
 * @zerohead/design/tokens.css reads. public/theme-boot.js applies the stored choices before the first
 * paint; this module applies a new one, and the stored ones again when the app starts.
 */
export type ThemeChoice = "system" | "dark" | "light";
export type LookId = "ashfall" | "photocopy";

export const THEME_KEY = "zerohead.theme";
export const LOOK_KEY = "zerohead.design";

export const LOOKS: readonly { id: LookId; label: string; says: string }[] = [
  { id: "ashfall", label: "Ashfall", says: "Charcoal, ash and an ember." },
  { id: "photocopy", label: "Photocopy", says: "Black, bone and one red." },
];

/** The page colour of each look and theme, for the browser's bar. */
export const THEME_PAGE = {
  ashfall: { dark: "#151413", light: "#f3f0ec" },
  photocopy: { dark: "#0d0d0d", light: "#f4f2ec" },
} as const;

const themeListeners = new Set<() => void>();

/** Hears each change of the look or the theme, wherever it was made. */
export function subscribeTheme(listener: () => void): () => void {
  themeListeners.add(listener);
  return () => {
    themeListeners.delete(listener);
  };
}

export function storedTheme(): ThemeChoice {
  const value = readStorage(THEME_KEY);
  return value === "dark" || value === "light" ? value : "system";
}

/** Any other word, such as that of a look which is gone, is the first one. */
export function storedLook(): LookId {
  return readStorage(LOOK_KEY) === "photocopy" ? "photocopy" : "ashfall";
}

/** What the page shows, also when the browser could not keep the choice. */
export function shownTheme(root: HTMLElement = document.documentElement): ThemeChoice {
  const mode = root.dataset.theme;
  return mode === "light" || mode === "dark" ? mode : "system";
}

export function shownLook(root: HTMLElement = document.documentElement): LookId {
  return root.dataset.design === "photocopy" ? "photocopy" : "ashfall";
}

function apply(look: LookId, choice: ThemeChoice): void {
  const root = document.documentElement;
  if (choice === "system") root.removeAttribute("data-theme");
  else root.setAttribute("data-theme", choice);
  if (look === "ashfall") root.removeAttribute("data-design");
  else root.setAttribute("data-design", look);
  // The browser's bar follows the page in force: the pick, or each system theme's own colour.
  for (const meta of Array.from(document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]'))) {
    const systemTheme = meta.media.includes("light") ? "light" : "dark";
    meta.content = THEME_PAGE[look][choice === "system" ? systemTheme : choice];
  }
  for (const listener of themeListeners) listener();
}

export function setTheme(choice: ThemeChoice): void {
  writeStorage(THEME_KEY, choice === "system" ? null : choice);
  apply(shownLook(), choice);
}

export function setLook(look: LookId): void {
  writeStorage(LOOK_KEY, look === "ashfall" ? null : look);
  apply(look, shownTheme());
}

apply(storedLook(), storedTheme());
