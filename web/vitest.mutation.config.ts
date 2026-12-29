import { realpathSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));

// Stryker copies web/ into a sandbox, where "../connect" and "../contract" are somewhere else. The linked design package
// still leads to the repository.
const repository = `${realpathSync(here("node_modules/@zerohead/design"))}/..`;

// Stryker runs only the unit tests of the logic. The page tests also reach this code, but they are
// slow, and a mutant that only a page test notices is a gap in the unit tests. Starting jsdom for every
// mutant is most of the time, so only the files that need it have it.
export default defineConfig({
  define: { __ZEROHEAD_HOSTED__: "false" },
  resolve: {
    alias: [
      { find: "@hpke/core", replacement: here("node_modules/@hpke/core") },
      { find: /^(?:\.\.\/)+connect\//, replacement: `${repository}/connect/` },
      { find: /^(?:\.\.\/)+contract\//, replacement: `${repository}/contract/` },
    ],
  },
  test: {
    globals: true,
    css: false,
    include: ["src/{lib,api,hosted}/**/*.test.ts"],
    environment: "node",
    environmentMatchGlobs: [
      [
        "src/{hosted/service,api/storage,lib/{appSignIn,attachmentUpload,captureUpload,companyGraph,desktop,modelFavorites,staleApp,tasks,theme,updates,useNow,view,wavEncode},lib/botChats/botChats}.test.ts",
        "jsdom",
      ],
    ],
    // Instrumented code is slower. The WAV tests loop over whole minutes of samples.
    testTimeout: 30_000,
  },
});
