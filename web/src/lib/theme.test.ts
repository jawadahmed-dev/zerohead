import { afterEach, describe, expect, it, vi } from "vitest";
import { LOOK_KEY, setLook, setTheme, storedLook, storedTheme, THEME_KEY, THEME_PAGE } from "./theme";

const root = document.documentElement;

afterEach(() => {
  window.localStorage.clear();
  root.removeAttribute("data-theme");
  root.removeAttribute("data-design");
  document.head.querySelectorAll('meta[name="theme-color"]').forEach((meta) => meta.remove());
  vi.restoreAllMocks();
});

async function readText(filePath: string): Promise<string> {
  const fs = (await import(/* @vite-ignore */ `node:${"fs"}`)) as {
    readFileSync: (file: string, encoding: string) => string;
  };
  return fs.readFileSync(filePath, "utf8");
}

/** The two theme-color metas of index.html. */
function addThemeColorMetas(): [HTMLMetaElement, HTMLMetaElement] {
  const make = (scheme: string, content: string) => {
    const meta = document.createElement("meta");
    meta.name = "theme-color";
    meta.media = `(prefers-color-scheme: ${scheme})`;
    meta.content = content;
    document.head.append(meta);
    return meta;
  };
  return [make("light", THEME_PAGE.ashfall.light), make("dark", THEME_PAGE.ashfall.dark)];
}

/** Runs public/theme-boot.js as the browser would, before the app. */
async function runBootScript(): Promise<void> {
  const source = await readText("public/theme-boot.js");
  new Function(source)();
}

describe("theme", () => {
  it("follows the system when nothing, or something unknown, is stored", () => {
    expect(storedTheme()).toBe("system");
    window.localStorage.setItem(THEME_KEY, "blue");
    expect(storedTheme()).toBe("system");
  });

  it("keeps Dark and Light in this browser and sets data-theme on <html>", () => {
    setTheme("light");
    expect(window.localStorage.getItem(THEME_KEY)).toBe("light");
    expect(root.getAttribute("data-theme")).toBe("light");
    expect(storedTheme()).toBe("light");

    setTheme("dark");
    expect(root.getAttribute("data-theme")).toBe("dark");
    expect(storedTheme()).toBe("dark");
  });

  it("System removes the stored choice and the attribute", () => {
    setTheme("dark");
    setTheme("system");
    expect(window.localStorage.getItem(THEME_KEY)).toBeNull();
    expect(root.hasAttribute("data-theme")).toBe(false);
  });

  it("applies the stored choice as soon as the module is loaded", async () => {
    window.localStorage.setItem(THEME_KEY, "light");
    vi.resetModules();
    await import("./theme");
    expect(root.getAttribute("data-theme")).toBe("light");
  });

  it("still applies a choice when storage cannot be used", () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    setTheme("dark");
    expect(root.getAttribute("data-theme")).toBe("dark");
    setTheme("system");
    expect(root.hasAttribute("data-theme")).toBe(false);
  });

  it("sets the browser's bar to the page colour of the theme in force", () => {
    const [lightMeta, darkMeta] = addThemeColorMetas();
    setTheme("dark");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.ashfall.dark, THEME_PAGE.ashfall.dark]);
    setTheme("light");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.ashfall.light, THEME_PAGE.ashfall.light]);
    setTheme("system");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.ashfall.light, THEME_PAGE.ashfall.dark]);
  });
});

describe("look", () => {
  it("starts with Ashfall, also for whoever had a look that is gone", () => {
    expect(storedLook()).toBe("ashfall");
    window.localStorage.setItem(LOOK_KEY, "alpine");
    expect(storedLook()).toBe("ashfall");
  });

  it("keeps Photocopy in this browser, and leaves the theme alone", () => {
    const [lightMeta, darkMeta] = addThemeColorMetas();
    setTheme("light");
    setLook("photocopy");
    expect(window.localStorage.getItem(LOOK_KEY)).toBe("photocopy");
    expect([root.dataset.design, root.dataset.theme]).toEqual(["photocopy", "light"]);
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.photocopy.light, THEME_PAGE.photocopy.light]);
    setTheme("system");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.photocopy.light, THEME_PAGE.photocopy.dark]);
    setLook("ashfall");
    expect(window.localStorage.getItem(LOOK_KEY)).toBeNull();
    expect(root.hasAttribute("data-design")).toBe(false);
  });
});

describe("theme-boot.js (before the first paint)", () => {
  it("uses the same key and page colours as the theme module and the design tokens", async () => {
    const boot = await readText("public/theme-boot.js");
    const tokens = await readText("node_modules/@zerohead/design/tokens.css");
    expect(boot).toContain(`var KEY = "${THEME_KEY}";`);
    expect(boot).toContain(`var LOOK_KEY = "${LOOK_KEY}";`);
    for (const [look, { dark, light }] of Object.entries(THEME_PAGE)) {
      expect(boot).toContain(`${look}: { dark: "${dark}", light: "${light}" }`);
      const base = look === "ashfall" ? ":root" : `:root[data-design="${look}"]`;
      const page = (selector: string) =>
        tokens.slice(tokens.indexOf(`${selector} {`)).match(/--page:\s*(#[0-9a-f]{6});/)?.[1];
      expect(page(`\n${base}`)).toBe(dark);
      expect(page(`${base}:not([data-theme="dark"])`)).toBe(light);
      expect(page(`\n${base}[data-theme="light"]`)).toBe(light);
    }
  });

  it("is a plain script in <head>, before the stylesheet and the app", async () => {
    const html = await readText("index.html");
    const tag = '<script src="/theme-boot.js"></script>';
    expect(html).toContain(tag);
    expect(html.indexOf(tag)).toBeLessThan(html.indexOf("</head>"));
    expect(html.indexOf(tag)).toBeLessThan(html.indexOf('<script type="module"'));
    expect(html.indexOf(tag)).toBeGreaterThan(html.lastIndexOf('name="theme-color"'));
  });

  it("applies the stored look, and none that is gone", async () => {
    const [lightMeta, darkMeta] = addThemeColorMetas();
    window.localStorage.setItem(LOOK_KEY, "photocopy");
    await runBootScript();
    expect(root.dataset.design).toBe("photocopy");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.photocopy.light, THEME_PAGE.photocopy.dark]);
    root.removeAttribute("data-design");
    window.localStorage.setItem(LOOK_KEY, "alpine");
    await runBootScript();
    expect(root.hasAttribute("data-design")).toBe(false);
  });

  it("applies the stored choice and the bar colour", async () => {
    const [lightMeta, darkMeta] = addThemeColorMetas();
    window.localStorage.setItem(THEME_KEY, "dark");
    await runBootScript();
    expect(root.getAttribute("data-theme")).toBe("dark");
    expect([lightMeta.content, darkMeta.content]).toEqual([THEME_PAGE.ashfall.dark, THEME_PAGE.ashfall.dark]);
  });

  it("leaves the system's theme when nothing valid is stored or storage fails", async () => {
    window.localStorage.setItem(THEME_KEY, "blue");
    await runBootScript();
    expect(root.hasAttribute("data-theme")).toBe(false);

    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    await runBootScript();
    expect(root.hasAttribute("data-theme")).toBe(false);
  });
});
