import { describe, expect, it } from "vitest";
import { fromPlace, hierarchyTree, historyChanges, holdsLimitable, placeOptions, placeValue } from "./organisation";
import type { ControlCenterRole, Department, EmployeeHistoryEntry, HierarchyEntry, Team } from "./types";

const department = (id: string, active = true) => ({ id, name: `Dept ${id}`, active }) as Department;
const team = (id: string, departmentId: string, active = true) => ({ id, departmentId, name: `Team ${id}`, active }) as Team;
const entry = (changes: Partial<EmployeeHistoryEntry> = {}) =>
  ({ fullName: "A", email: "a@example.com", designation: null, departmentName: "HR", teamName: null, managerName: null, status: "ACTIVE", ...changes }) as EmployeeHistoryEntry;

describe("places", () => {
  it("round trips a department with and without a team", () => {
    expect(fromPlace(placeValue("d", "t"))).toEqual({ departmentId: "d", teamId: "t" });
    expect(fromPlace(placeValue("d", null))).toEqual({ departmentId: "d", teamId: null });
    expect(fromPlace(null)).toEqual({ departmentId: null, teamId: null });
  });

  it("offers what is open, and what is already held", () => {
    const values = (held?: string) =>
      placeOptions([department("d"), department("e", false)], [team("t", "d"), team("u", "d", false), team("v", "e")], held).map(({ value }) => value);
    expect(values()).toEqual(["d|", "d|t"]);
    expect(values("d|u")).toEqual(["d|", "d|t", "d|u"]);
    expect(values("e|")).toEqual(["d|", "d|t", "e|"]);
  });
});

it("says what one change altered", () => {
  expect(historyChanges(entry({ departmentName: "Sales", managerName: "B" }), entry())).toEqual([
    "Department: HR → Sales",
    "Manager: none → B",
  ]);
  expect(historyChanges(entry())).toContain("Department: HR");
  expect(historyChanges(entry(), entry())).toEqual([]);
});

it("puts someone whose manager is out of sight at the top", () => {
  const person = (id: string, managerId: string | null) => ({ id, managerId }) as HierarchyEntry;
  const tree = hierarchyTree([person("c", "b"), person("b", "hidden"), person("a", null)]);
  expect(tree.map(({ id }) => id)).toEqual(["b", "a"]);
  expect(tree[0].reports.map(({ id }) => id)).toEqual(["c"]);
});

it("limits only a role that has something to limit", () => {
  const permissions = [{ code: "CC_EMPLOYEE_VIEW", area: "", description: "", scopable: true, privileged: false }, { code: "X", area: "", description: "", scopable: false, privileged: false }];
  const role = (held: string[], superAdmin = false) => ({ permissions: held, superAdmin }) as ControlCenterRole;
  expect(holdsLimitable(role(["X", "CC_EMPLOYEE_VIEW"]), permissions)).toBe(true);
  expect(holdsLimitable(role(["X"]), permissions)).toBe(false);
  expect(holdsLimitable(role(["CC_EMPLOYEE_VIEW"], true), permissions)).toBe(false);
});
