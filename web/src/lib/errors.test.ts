import { describe, expect, it } from "vitest";
import { ApiError } from "../api/types";
import { retryQuery } from "./errors";

describe("asking again after a failure", () => {
  it("asks once more, and not at all for what is not there", () => {
    expect(retryQuery(0, new ApiError({ code: "internal", message: "x" }))).toBe(true);
    expect(retryQuery(1, new ApiError({ code: "internal", message: "x" }))).toBe(false);
    expect(retryQuery(0, new Error("lost"))).toBe(true);
    expect(retryQuery(0, new ApiError({ code: "not_found", message: "x" }))).toBe(false);
    expect(retryQuery(0, new ApiError({ code: "invalid", message: "x" }))).toBe(false);
  });
});
