import { describe, expect, it } from "vitest";
import type { TaskActivity, WorkflowState } from "@/lib/types";
import {
  describeActivity,
  fromPlaceValue,
  overdue,
  placeChoices,
  placeValue,
  removeState,
  renameState,
  statesProblem,
} from "@/lib/work";

const state = (code: string, category: WorkflowState["category"], initial = false, ...next: string[]): WorkflowState => ({
  code,
  name: code.toLowerCase(),
  category,
  initial,
  next,
});

const activity = (kind: TaskActivity["kind"], before: object | null, after: object | null): TaskActivity => ({
  id: 1,
  kind,
  actor: "Asha",
  before: before as Record<string, unknown> | null,
  after: after as Record<string, unknown> | null,
  occurredAt: "2026-12-02T10:00:00Z",
});

describe("overdue", () => {
  it("counts only unfinished tasks whose due day has passed", () => {
    expect(overdue("2026-12-01", "ACTIVE", "2026-12-02")).toBe(true);
    expect(overdue("2026-12-01", "OPEN", "2026-12-02")).toBe(true);
    expect(overdue("2026-12-02", "ACTIVE", "2026-12-02")).toBe(false);
    expect(overdue("2026-12-01", "DONE", "2026-12-02")).toBe(false);
    expect(overdue("2026-12-01", "CANCELLED", "2026-12-02")).toBe(false);
    expect(overdue(null, "OPEN", "2026-12-02")).toBe(false);
  });
});

describe("describeActivity", () => {
  it("says what changed, from what to what", () => {
    expect(describeActivity(activity("CHANGED", { title: "A", priority: "LOW" }, { title: "B", priority: "URGENT" }))).toEqual([
      "Title: A → B",
      "Priority: Low → Urgent",
    ]);
    expect(describeActivity(activity("CHANGED", { dueOn: null }, { dueOn: "2026-12-05" }))).toEqual([
      "Due: none → 2026-12-05",
    ]);
  });

  it("does not repeat a long description", () => {
    expect(describeActivity(activity("CHANGED", { description: "x" }, { description: "y" }))).toEqual([
      "Changed the description",
    ]);
  });

  it("names moves, the people on it and files", () => {
    expect(describeActivity(activity("MOVED", { state: "To do" }, { state: "In progress", note: "Starting" }))).toEqual([
      "Moved from To do to In progress",
      "“Starting”",
    ]);
    expect(describeActivity(activity("ASSIGNED", { assignees: [] }, { assignees: ["Asha", "Ravi"] }))).toEqual([
      "With: nobody → Asha, Ravi",
    ]);
    expect(describeActivity(activity("FILE_ADDED", null, { file: "a.pdf" }))).toEqual(["Added a.pdf"]);
    expect(describeActivity(activity("FILE_REMOVED", { file: "a.pdf" }, null))).toEqual(["Removed a.pdf"]);
  });
});

describe("statesProblem", () => {
  const good = [state("TODO", "OPEN", true, "DONE"), state("DONE", "DONE")];

  it("accepts a workflow with one start and somewhere to finish", () => {
    expect(statesProblem(good)).toBeNull();
  });

  it("refuses what the database would refuse", () => {
    expect(statesProblem([good[0]])).toMatch(/2 to 20/);
    expect(statesProblem([good[0], state("TODO", "DONE")])).toMatch(/own code/);
    expect(statesProblem([good[0], state("done", "DONE")])).toMatch(/capital/);
    expect(statesProblem([state("TODO", "OPEN", true), state("DONE", "DONE", true)])).toMatch(/exactly one/);
    expect(statesProblem([state("TODO", "OPEN"), state("DONE", "DONE")])).toMatch(/exactly one/);
    expect(statesProblem([state("TODO", "DONE", true), state("X", "DONE")])).toMatch(/cannot start/);
    expect(statesProblem([state("TODO", "OPEN", true, "X"), state("X", "ACTIVE")])).toMatch(/finish/);
    expect(statesProblem([state("TODO", "OPEN", true, "GONE"), state("DONE", "DONE")])).toMatch(/another state/);
    expect(statesProblem([state("TODO", "OPEN", true, "TODO"), state("DONE", "DONE")])).toMatch(/another state/);
  });
});

describe("renameState and removeState", () => {
  const states = [state("TODO", "OPEN", true, "DOING"), state("DOING", "ACTIVE", false, "DONE"), state("DONE", "DONE")];

  it("keeps the moves into a renamed state", () => {
    expect(renameState(states, 1, "WORKING").map(({ code, next }) => [code, next])).toEqual([
      ["TODO", ["WORKING"]],
      ["WORKING", ["DONE"]],
      ["DONE", []],
    ]);
  });

  it("drops the moves into a removed state", () => {
    expect(removeState(states, 1).map(({ code, next }) => [code, next])).toEqual([
      ["TODO", []],
      ["DONE", []],
    ]);
  });
});

describe("places and workflows", () => {
  it("turns a place into one value and back", () => {
    expect(placeValue("d", "t")).toBe("d|t");
    expect(placeValue("d", null)).toBe("d|");
    expect(placeValue(null, null)).toBe("");
    expect(fromPlaceValue("d|t")).toEqual({ departmentId: "d", teamId: "t" });
    expect(fromPlaceValue("d|")).toEqual({ departmentId: "d", teamId: null });
    expect(fromPlaceValue(undefined)).toEqual({ departmentId: null, teamId: null });
    expect(
      placeChoices([
        { departmentId: "d", departmentName: "Support", teamId: null, teamName: null },
        { departmentId: "d", departmentName: "Support", teamId: "t", teamName: "Tier 1" },
      ]),
    ).toEqual([
      { value: "d|", label: "Support" },
      { value: "d|t", label: "Support: Tier 1" },
    ]);
  });

});
