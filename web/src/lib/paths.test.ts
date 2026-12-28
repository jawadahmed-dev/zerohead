import { describe, expect, it } from "vitest";
import {
  joinChildPath,
  looksAbsolutePath,
  pathBasename,
  pathParent,
  splitBreadcrumbs,
} from "./paths";

describe("paths helpers", () => {
  it("recognizes POSIX, Windows drive, and UNC absolute paths", () => {
    expect(looksAbsolutePath("/")).toBe(true);
    expect(looksAbsolutePath("/home/jawad/code")).toBe(true);
    expect(looksAbsolutePath("C:\\Users\\jawad")).toBe(true);
    expect(looksAbsolutePath("D:/repos/app")).toBe(true);
    expect(looksAbsolutePath("\\\\server\\share\\repo")).toBe(true);
    expect(looksAbsolutePath("relative/path")).toBe(false);
    expect(looksAbsolutePath("  ")).toBe(false);
  });

  it("extracts basenames and returns empty string for roots", () => {
    expect(pathBasename("/")).toBe("");
    expect(pathBasename("///")).toBe("");
    expect(pathBasename("/home/jawad/code/")).toBe("code");
    expect(pathBasename("C:\\")).toBe("");
    expect(pathBasename("C:\\Users\\jawad\\code\\")).toBe("code");
    expect(pathBasename("\\\\server\\share")).toBe("");
    expect(pathBasename("\\\\server\\share\\repo")).toBe("repo");
  });

  it("computes parents cleanly across POSIX, Windows drive, and UNC paths", () => {
    expect(pathParent("/")).toBeNull();
    expect(pathParent("/home")).toBe("/");
    expect(pathParent("/home/jawad/code/")).toBe("/home/jawad");
    expect(pathParent("C:\\")).toBeNull();
    expect(pathParent("C:\\Users")).toBe("C:\\");
    expect(pathParent("C:\\Users\\jawad\\code")).toBe("C:\\Users\\jawad");
    expect(pathParent("\\\\server\\share")).toBeNull();
    expect(pathParent("\\\\server\\share\\repo")).toBe("\\\\server\\share");
    expect(pathParent("\\\\server\\share\\repo\\sub")).toBe("\\\\server\\share\\repo");
  });

  it("splits breadcrumbs on POSIX, Windows drive, and UNC paths", () => {
    expect(splitBreadcrumbs("/")).toEqual([{ label: "/", path: "/" }]);
    expect(splitBreadcrumbs("/home/jawad/code")).toEqual([
      { label: "/", path: "/" },
      { label: "home", path: "/home" },
      { label: "jawad", path: "/home/jawad" },
      { label: "code", path: "/home/jawad/code" },
    ]);
    expect(splitBreadcrumbs("C:\\")).toEqual([{ label: "C:\\", path: "C:\\" }]);
    expect(splitBreadcrumbs("C:\\Users\\jawad\\code")).toEqual([
      { label: "C:\\", path: "C:\\" },
      { label: "Users", path: "C:\\Users" },
      { label: "jawad", path: "C:\\Users\\jawad" },
      { label: "code", path: "C:\\Users\\jawad\\code" },
    ]);
    expect(splitBreadcrumbs("\\\\server\\share\\repo")).toEqual([
      { label: "\\\\server\\share", path: "\\\\server\\share" },
      { label: "repo", path: "\\\\server\\share\\repo" },
    ]);
  });

  it("reads a path with spaces around it, doubled separators and either slash", () => {
    expect(looksAbsolutePath("  /srv ")).toBe(true);
    expect(pathBasename("  /srv//app ")).toBe("app");
    expect(pathBasename("c:/Users//me")).toBe("me");
    expect(pathParent(" c:/Users//me/ ")).toBe("C:\\Users");
    expect(pathParent("\\\\server\\\\share//repo\\sub")).toBe("\\\\server\\share\\repo");
    expect(splitBreadcrumbs(" /srv ").map((part) => part.path)).toEqual(["/", "/srv"]);
  });

  it("does its best with a path that starts nowhere", () => {
    expect([pathBasename(""), pathBasename("  "), pathBasename("a/b"), pathBasename("a\\b\\"), pathBasename("\\")]).toEqual(["", "", "b", "b", ""]);
    expect([pathParent(""), pathParent("a"), pathParent("a/b/c"), pathParent("a\\b\\c"), pathParent("a\\b/c")]).toEqual([null, null, "a/b", "a\\b", "a/b"]);
    expect(pathParent("\\\\server")).toBeNull();
    expect(splitBreadcrumbs("  ")).toEqual([]);
    expect(splitBreadcrumbs(" a/b ")).toEqual([{ label: "a/b", path: "a/b" }]);
    expect(looksAbsolutePath("x/C:\\a")).toBe(false);
  });

  it("joins to the root of a drive or a share, and to a base that ends in separators", () => {
    expect(joinChildPath("C:\\", "dev")).toBe("C:\\dev");
    expect(joinChildPath("C:", "dev")).toBe("C:\\dev");
    expect(joinChildPath("C:/", "dev")).toBe("C:/dev");
    expect(joinChildPath(" \\\\server\\share ", "repo")).toBe("\\\\server\\share\\repo");
    expect(joinChildPath("/srv//", "app")).toBe("/srv/app");
    expect(joinChildPath("/srv/a:b", "app")).toBe("/srv/a:b/app");
  });

  it("joins child paths using the base path style", () => {
    expect(joinChildPath("/tmp/app", ".agents/skills")).toBe("/tmp/app/.agents/skills");
    expect(joinChildPath("/", "srv")).toBe("/srv");
    expect(joinChildPath("C:\\dev\\app\\", ".agents\\skills")).toBe("C:\\dev\\app\\.agents\\skills");
    expect(joinChildPath(joinChildPath("C:/dev/app", ".agents"), "skills")).toBe(
      "C:/dev/app/.agents/skills",
    );
  });
});
