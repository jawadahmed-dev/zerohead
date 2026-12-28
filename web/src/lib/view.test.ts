import { beforeEach, describe, expect, it, vi } from "vitest";
import type { Company } from "../api/types";
import { forgetBotChats } from "./botChats/forget";
import { keepList, keptList, keptPlace, wasRead } from "./botChats/kept";
import { changeFirstStart, computerKey, endFirstStart, firstStart, setStarting, startsHere } from "./firstStart";
import { forgetViews, placeIn, rememberPlace, setView, storedView, VIEW_KEY, viewOf } from "./view";

const newWindow = () => forgetViews();
const broken = () => {
  const full = () => {
    throw new DOMException("no storage", "SecurityError");
  };
  const spies = [vi.spyOn(Storage.prototype, "getItem"), vi.spyOn(Storage.prototype, "setItem")].map((spy) => spy.mockImplementation(full));
  return () => spies.forEach((spy) => spy.mockRestore());
};

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  forgetViews();
  endFirstStart();
});

describe("the view", () => {
  it("is Workspace until Chats is chosen, and is kept", () => {
    expect(storedView()).toBe("workspace");
    setView("chats");
    newWindow();
    expect(storedView()).toBe("chats");
    setView("workspace");
    expect(localStorage.getItem(VIEW_KEY)).toBeNull();
    newWindow();
    expect(storedView()).toBe("workspace");
  });

  it("holds for the page when the browser stores nothing", () => {
    const restore = broken();
    setView("chats");
    rememberPlace("co", "/tasks/t1");
    expect(storedView()).toBe("chats");
    expect(placeIn("workspace", "co")).toBe("/tasks/t1");
    restore();
  });

  it("goes back to the last place of the same company only", () => {
    rememberPlace("co", "/tasks/t1?show=all");
    rememberPlace("co", "/chats/a1?thread=2");
    newWindow();
    expect(placeIn("workspace", "co")).toBe("/tasks/t1?show=all");
    expect(placeIn("chats", "co")).toBe("/chats/a1?thread=2");
    expect([placeIn("workspace", "other"), placeIn("chats", "other")]).toEqual(["/", "/chats"]);
  });

  it("starts anew from a place that cannot be read", () => {
    sessionStorage.setItem("zerohead.view_places", "{");
    expect(placeIn("chats", "co")).toBe("/chats");
    expect([viewOf("/chats/a1"), viewOf("/tasks")]).toEqual(["chats", "workspace"]);
  });
});

describe("the first start", () => {
  const company = (id: string, name = id) => ({ id, name }) as Company;

  it("keeps what was typed for this window", () => {
    expect(firstStart()).toEqual({ name: "", what: "", company: "Personal" });
    changeFirstStart({ name: "Ada" });
    changeFirstStart({ what: "Email" });
    expect(JSON.parse(sessionStorage.getItem("zerohead.first_start")!)).toEqual({ name: "Ada", what: "Email", company: "Personal" });
    endFirstStart();
    expect(sessionStorage.getItem("zerohead.first_start")).toBeNull();
    expect(firstStart().name).toBe("");
  });

  it("goes on with one that a reload cut short, and forgets one that cannot be read", () => {
    sessionStorage.setItem("zerohead.first_start", JSON.stringify({ name: "Bo", company_id: "c1" }));
    expect(firstStart()).toEqual({ name: "Bo", what: "", company: "Personal", company_id: "c1" });
    endFirstStart();
    sessionStorage.setItem("zerohead.first_start", "{");
    expect(firstStart().name).toBe("");
  });

  // A wrong yes hides the app behind the first screen, and a wrong no makes a second company.
  it("is under way only on its computer, while it is at work or has a company without a bot", () => {
    const here = (start: object, companies: Company[] = []) => startsHere({ ...firstStart(), owner: "local", ...start }, "local", companies);
    expect(here({})).toBe(false);
    expect(here({ company_id: "c1" }, [company("c1")])).toBe(true);
    expect(here({ company_id: "c1" }, [company("c2")])).toBe(false);
    expect(here({ tried: "Mine" }, [company("c1", "Mine")])).toBe(true);
    expect(here({ tried: "Mine" }, [company("c1", "Other")])).toBe(false);
    expect(here({ tried: "Mine" }, [company("c1", "Mine"), company("c2")])).toBe(false);
    expect(here({ tried: "Mine" })).toBe(false);
    setStarting(true);
    expect(here({})).toBe(true);
    expect(here({ owner: "other" })).toBe(false);
    setStarting(false);
    expect(here({})).toBe(false);
    expect([computerKey(null), computerKey("r1")]).toEqual(["local", "r1"]);
  });
});

it("knows the place in a chat only on the way back, and nothing after a sign-out", () => {
  keptPlace("c", false).note({ seq: 4, top: 10 });
  expect(keptPlace("c", true).begin).toEqual({ seq: 4, top: 10 });
  expect(keptPlace("c", false).begin).toBeUndefined();
  expect([wasRead("c"), wasRead("d")]).toEqual([true, false]);
  keepList("co", { top: 5 });
  keepList("co", { open: ["a1"] });
  expect(keptList("co")).toEqual({ open: ["a1"], top: 5 });
  changeFirstStart({ name: "Ada" });
  forgetBotChats();
  expect(wasRead("c")).toBe(false);
  expect(keptList("co")).toEqual({ open: [], top: 0 });
  expect(firstStart().name).toBe("");
});
