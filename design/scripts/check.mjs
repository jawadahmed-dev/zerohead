// The design package's checks, run with `node --test` (`pnpm --dir design check`). No dependencies.
//
// 1. Every colour, corner and spacing value in DESIGN.md's frontmatter equals its token in
//    tokens.css, and both copies of each light theme are the same.
// 2. Contrast (WCAG 2.2 AA), in both looks, light and dark. See-through colours
//    are measured composited over the surface they sit on.

import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

const here = (path) => fileURLToPath(new URL(path, import.meta.url));
const DESIGN_MD = readFileSync(here("../../DESIGN.md"), "utf8");
const TOKENS_CSS = readFileSync(here("../tokens.css"), "utf8");

const LOOKS = ["ashfall", "photocopy"];
const MODES = ["dark", "light"];
/** In tokens.css and not in DESIGN.md: the dimmed page behind a dialog, and what needs no table. */
const NOT_LISTED = /^--(overlay|shade|shadow|font|rounded|radius|title|fur|sidebar|space|column|motion)/;

// Corners, spacing and motion: DESIGN.md section and key -> token (Ashfall's, and what both looks share).
const OTHER_TOKENS = {
  rounded: {
    control: "--rounded-control",
    card: "--rounded-card",
    input: "--rounded-input",
    scene: "--rounded-scene",
    "site-shot": "--rounded-site-shot",
    agent: "--rounded-agent",
  },
  spacing: {
    xs: "--space-xs",
    sm: "--space-sm",
    md: "--space-md",
    lg: "--space-lg",
    xl: "--space-xl",
    sidebar: "--sidebar-width",
    column: "--column-width",
  },
  motion: {
    fast: "--motion-fast",
    base: "--motion-base",
  },
};

// --- Parsing -------------------------------------------------------------------------------------

/** One top-level section of the frontmatter (`colors:`, `rounded:`, ...) as key -> value. */
function frontmatterSection(markdown, section) {
  const front = markdown.split(/^---$/m)[1];
  assert.ok(front, "DESIGN.md has no frontmatter");
  const values = {};
  let inside = false;
  for (const line of front.split("\n")) {
    if (/^\S/.test(line)) inside = line.startsWith(`${section}:`);
    else if (inside) {
      const match = line.match(/^ {2}([a-z0-9-]+):\s*(?:"([^"]*)"|([^"#\s][^#]*?))\s*(?:#.*)?$/);
      if (match) values[match[1]] = match[2] ?? match[3];
    }
  }
  return values;
}

/** Declarations of tokens.css per selector (blocks with the same selector are merged). */
function cssBlocks(css) {
  const blocks = {};
  const plain = css.replace(/\/\*[\s\S]*?\*\//g, "");
  for (const [, selector, body] of plain.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const key = selector.trim().replace(/\s+/g, " ");
    blocks[key] ??= {};
    for (const [, name, value] of body.matchAll(/(--[a-z0-9-]+)\s*:\s*([^;]+);/gi)) {
      blocks[key][name] = value.trim().replace(/\s+/g, " ");
    }
  }
  return blocks;
}

/** A colour as [r, g, b, a]: #rgb, #rrggbb, rgb(r g b / a) or rgb(r, g, b, a). */
function parseColour(value) {
  const v = value.trim().toLowerCase();
  const hex = v.match(/^#([0-9a-f]{3}|[0-9a-f]{6})$/);
  if (hex) {
    const h = hex[1].length === 3 ? [...hex[1]].map((c) => c + c).join("") : hex[1];
    return [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16)).concat(1);
  }
  const fn = v.match(/^rgba?\(\s*([\d.]+)[\s,]+([\d.]+)[\s,]+([\d.]+)\s*(?:[/,]\s*([\d.]+%?))?\s*\)$/);
  if (fn) {
    const alpha = fn[4] === undefined ? 1 : fn[4].endsWith("%") ? parseFloat(fn[4]) / 100 : Number(fn[4]);
    return [Number(fn[1]), Number(fn[2]), Number(fn[3]), alpha];
  }
  throw new Error(`Not a colour this check understands: ${value}`);
}

function sameColour(a, b) {
  return a.slice(0, 3).every((c, i) => c === b[i]) && Math.abs(a[3] - b[3]) < 1e-9;
}

/** A see-through colour over an opaque one. */
function over([r, g, b, a], [br, bg, bb]) {
  return [r * a + br * (1 - a), g * a + bg * (1 - a), b * a + bb * (1 - a), 1];
}

function luminance([r, g, b]) {
  const lin = (c) => {
    const s = c / 255;
    return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function contrast(a, b) {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

// --- The parsed files ----------------------------------------------------------------------------

const blocks = cssBlocks(TOKENS_CSS);
const root = (look) => (look === "ashfall" ? ":root" : `:root[data-design="${look}"]`);
/** Each look in each mode, as a browser puts it together: light changes only what it names. */
const theme = Object.fromEntries(
  LOOKS.flatMap((look) => {
    const dark = { ...blocks[":root"], ...blocks[root(look)] };
    return [[`${look}-dark`, dark], [`${look}-light`, { ...dark, ...blocks[`${root(look)}[data-theme="light"]`] }]];
  }),
);

// --- 1. DESIGN.md and tokens.css agree -----------------------------------------------------------

test("DESIGN.md lists every colour of tokens.css, with the same value", () => {
  const colours = frontmatterSection(DESIGN_MD, "colors");
  const wanted = {};
  for (const look of LOOKS) {
    for (const mode of MODES) {
      const block = blocks[mode === "dark" ? root(look) : `${root(look)}[data-theme="light"]`];
      for (const [name, value] of Object.entries(block)) {
        if (!NOT_LISTED.test(name) && !value.startsWith("var(")) wanted[`${look}-${mode}-${name.slice(2)}`] = value;
      }
    }
  }
  assert.ok(Object.keys(wanted).length > 80, "the colours of tokens.css were not found");
  assert.deepEqual(Object.keys(colours).sort(), Object.keys(wanted).sort());
  for (const [key, value] of Object.entries(wanted)) {
    assert.ok(sameColour(parseColour(colours[key]), parseColour(value)), `${key}: tokens.css ${value}, DESIGN.md ${colours[key]}`);
  }
});

test("every corner, spacing and motion value of DESIGN.md has a token, with the same value", () => {
  for (const [section, tokens] of Object.entries(OTHER_TOKENS)) {
    const values = frontmatterSection(DESIGN_MD, section);
    assert.ok(Object.keys(values).length > 0, `DESIGN.md has no ${section} section`);
    for (const [key, value] of Object.entries(values)) {
      const token = tokens[key];
      assert.ok(token, `DESIGN.md ${section}.${key} has no token in OTHER_TOKENS`);
      assert.equal(theme["ashfall-dark"][token], value, `${token} differs from DESIGN.md ${section}.${key}`);
    }
    for (const key of Object.keys(tokens)) {
      assert.ok(key in values, `OTHER_TOKENS names ${section}.${key}, which DESIGN.md does not have`);
    }
  }
});

test("light is the same whether the system or the owner picks it, and sets what dark sets", () => {
  for (const look of LOOKS) {
    const light = blocks[`${root(look)}[data-theme="light"]`];
    assert.deepEqual(blocks[`${root(look)}:not([data-theme="dark"])`], light);
    assert.match(TOKENS_CSS.slice(0, TOKENS_CSS.indexOf(`${root(look)}:not(`)), /@media \(prefers-color-scheme: light\) \{\s*$/);
    for (const other of LOOKS) assert.deepEqual(Object.keys(light), Object.keys(blocks[`${root(other)}[data-theme="light"]`]));
    for (const name of Object.keys(light)) assert.ok(blocks[root(look)][name], `${look}: ${name} is set in light only`);
  }
});

test("every name a token uses is defined", () => {
  const defined = new Set(Object.values(blocks).flatMap((block) => Object.keys(block)));
  for (const [, ref] of TOKENS_CSS.matchAll(/var\((--[a-z0-9-]+)\)/g)) assert.ok(defined.has(ref), ref);
});

// What each name the app used before must point at (plan/07 §4). A change such as
// `--warning: var(--water)` or `--danger: var(--light)` fails here.
const ALIASES = {
  "--bg": "var(--page)",
  "--surface": "var(--raised)",
  "--surface-sidebar": "var(--side)",
  "--surface-subtle": "var(--hover)",
  "--surface-hover": "var(--hover)",
  "--border": "var(--line)",
  "--border-strong": "var(--field-line)",
  "--accent": "var(--text)",
  "--accent-text": "var(--text)",
  "--accent-soft": "var(--current)",
  "--accent-solid": "var(--action)",
  "--accent-solid-hover": "var(--action-hover)",
  "--accent-solid-text": "var(--action-text)",
  "--accent-hover": "var(--action-hover)",
  "--warning": "var(--light)",
  "--warning-soft": "var(--current)",
  "--danger": "var(--text)",
  "--danger-soft": "var(--current)",
  "--success": "var(--text-secondary)",
  "--success-soft": "var(--current)",
};

test("the app's old names point at the right tokens, in both looks", () => {
  for (const [name, target] of Object.entries(ALIASES)) {
    assert.equal(blocks[":root"][name], target, `${name} must be ${target}`);
    for (const [selector, block] of Object.entries(blocks)) {
      if (selector !== ":root") assert.equal(block[name], undefined, `${name} must not be redefined in ${selector}`);
    }
  }
});

// --- 2. Contrast ---------------------------------------------------------------------------------

test("the number on the sun, the headline on the sky and the names on the ground", () => {
  for (const [which, t] of Object.entries(theme)) {
    for (const [fg, bg, min] of [
      ["--needs-disc-text", "--needs-disc", 4.5],
      ["--text", "--sky", 4.5],
      ["--ground-text", "--scene-ground", 4.5],
      ["--ground-muted", "--scene-ground", 4.5],
    ]) {
      const ratio = contrast(parseColour(t[fg]), parseColour(t[bg]));
      assert.ok(ratio >= min, `${which}: ${fg} on ${bg}: ${ratio.toFixed(2)}`);
    }
  }
});

// The dotted lines of threads (DESIGN.md, "Thread lines") use --light, --done, --text-muted and
// --water, so their 3 to 1 on every surface and on the current row is part of the checks below.
const TEXT_TOKENS = ["--text", "--text-secondary", "--text-muted", "--light", "--done"];

/** The lowest ratio measured for each colour, per theme (reported by the last test). */
const lowest = Object.fromEntries(Object.keys(theme).map((name) => [name, {}]));

for (const which of Object.keys(theme)) {
  test(`contrast: ${which}`, () => {
    const t = theme[which];
    const colour = (name) => parseColour(t[name]);
    const surfaces = { page: colour("--page"), sidebar: colour("--side"), raised: colour("--raised") };
    const failures = [];
    const need = (label, fg, bg, min, record) => {
      const ratio = contrast(fg, bg);
      if (record) lowest[which][record] = Math.min(lowest[which][record] ?? Infinity, ratio);
      if (ratio < min) failures.push(`${label}: ${ratio.toFixed(2)}:1 < ${min}:1`);
    };
    // Every surface, plain and under the see-through current-item fill (the
    // current nav item, labels, the "-soft" fills of the app).
    for (const [surfaceName, surface] of Object.entries(surfaces)) {
      for (const [under, bg] of [["", surface], ["current over ", over(colour("--current"), surface)]]) {
        for (const name of TEXT_TOKENS) need(`${name} on ${under}${surfaceName}`, colour(name), bg, 4.5, name);
        need(`--water on ${under}${surfaceName}`, colour("--water"), bg, 3, "--water");
        for (let i = 1; i <= 6; i++) {
          const name = `--chart-${i}`;
          need(`${name} on ${under}${surfaceName}`, colour(name), bg, 3, name);
        }
      }
      // The edge of every field and outline button, wherever it sits.
      need(`--field-line on ${surfaceName}`, colour("--field-line"), surface, 3, "--field-line");
    }
    need("--action-text on --action", colour("--action-text"), colour("--action"), 4.5, "--action-text");
    need("--action-text on --action-hover", colour("--action-text"), colour("--action-hover"), 4.5, "--action-text");

    // Bars (budget and usage): each fill against the empty track (the hover fill on a card),
    // and the warning mark (a text-coloured core with a card-coloured edge) on every fill.
    const track = over(colour("--hover"), surfaces.raised);
    for (const fill of ["--text-muted", "--text", "--light", "--action"]) {
      need(`bar fill ${fill} on the track`, colour(fill), track, 3);
      need(`bar mark edge on ${fill}`, surfaces.raised, colour(fill), 3);
    }
    need("bar mark core on its edge", colour("--text"), surfaces.raised, 3);

    assert.deepEqual(failures, [], `${which}:\n  ${failures.join("\n  ")}`);
  });
}

test("the lowest contrast measured (for DESIGN.md)", (t) => {
  for (const which of Object.keys(theme)) {
    const figures = Object.entries(lowest[which]).map(([name, ratio]) => `${name} ${ratio.toFixed(2)}:1`);
    assert.ok(figures.length >= 7, "the contrast tests did not run first");
    t.diagnostic(`${which}: ${figures.join(", ")}`);
  }
});

// The functions above are tested once against known values, so a broken formula cannot pass.
test("the contrast formula gives the known values", () => {
  assert.equal(contrast([0, 0, 0, 1], [255, 255, 255, 1]).toFixed(2), "21.00");
  assert.equal(contrast([118, 118, 118, 1], [255, 255, 255, 1]).toFixed(2), "4.54");
  assert.deepEqual(over([255, 255, 255, 0.5], [0, 0, 0, 1]), [127.5, 127.5, 127.5, 1]);
  assert.deepEqual(parseColour("rgb(236 231 220 / .06)"), [236, 231, 220, 0.06]);
  assert.deepEqual(parseColour("#abc"), [170, 187, 204, 1]);
});
