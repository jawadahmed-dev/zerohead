import { defineConfig } from "vitest/config";

// Stryker mutates the device library, whose tests run in Node. The service's own tests run inside the
// Workers runtime, which Stryker's test runner cannot drive.
export default defineConfig({
  test: { include: ["test/device/*.test.ts"], environment: "node" },
});
