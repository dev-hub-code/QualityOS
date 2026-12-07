import { describe, expect, it } from "vitest";
import {
  basisNote,
  currentTargets,
  formatFigure,
  monthLabel,
  splitMeasures,
  targetMonths,
  targetText,
  unitKey,
  unitLabel,
  upcomingTargets,
} from "./performance";
import type { PerformanceMeasure } from "./types";

const measure = (
  code: string,
  departmentCode: string | null,
): PerformanceMeasure => ({
  code,
  departmentCode,
  name: code,
  description: "",
  unit: "COUNT",
  better: "HIGHER",
});

describe("department performance", () => {
  it("reads each kind of figure, and nothing to measure as a dash", () => {
    expect(formatFigure("COUNT", 1234)).toBe("1,234");
    expect(formatFigure("PERCENT", 87.5)).toBe("87.5%");
    expect(formatFigure("HOURS", 1)).toBe("1 hour");
    expect(formatFigure("DAYS", 12.25)).toBe("12.3 days");
    expect(formatFigure("RUPEES", 120000)).toBe("₹1,20,000");
    expect(formatFigure("PERCENT", null)).toBe("–");
  });

  it("names months, departments and teams", () => {
    expect(monthLabel("2026-01")).toBe("Jan 2026");
    const team = {
      departmentId: "d",
      departmentCode: "SUPPORT",
      departmentName: "Support",
      teamId: "t",
      teamName: "Tier 1",
    };
    expect(unitLabel(team)).toBe("Support: Tier 1");
    expect(unitLabel({ ...team, teamId: null, teamName: null })).toBe(
      "Support",
    );
    expect(unitKey(team)).toBe("d/t");
  });

  it("says what a share or a median is of", () => {
    const figure = {
      month: "2026-11",
      soFar: false,
      value: 50,
      basis: 4,
      targetComparison: null,
      targetValue: null,
      met: null,
    };
    expect(basisNote(figure)).toBe("of 4");
    expect(basisNote({ ...figure, basis: null })).toBeNull();
  });

  it("puts the measures every department has before the department's own", () => {
    const lines = [
      { measure: measure("TICKETS_RESOLVED", "SUPPORT") },
      { measure: measure("TASKS_FINISHED", null) },
    ];
    const { common, own } = splitMeasures(lines);
    expect(common.map(({ measure }) => measure.code)).toEqual([
      "TASKS_FINISHED",
    ]);
    expect(own.map(({ measure }) => measure.code)).toEqual([
      "TICKETS_RESOLVED",
    ]);
  });
});

describe("department performance targets", () => {
  it("reads a target", () => {
    expect(targetText("COUNT", "AT_LEAST", 5)).toBe("at least 5");
    expect(targetText("HOURS", "AT_MOST", 2.5)).toBe("at most 2.5 hours");
    expect(targetText("PERCENT", "NONE", null)).toBe("no target");
    expect(targetText("PERCENT", null, null)).toBe("no target");
  });

  it("offers this month and the eleven after it, across a year's end", () => {
    const months = targetMonths("2026-12-04");
    expect(months).toHaveLength(12);
    expect(months.slice(0, 2)).toEqual(["2026-12", "2027-01"]);
    expect(months.at(-1)).toBe("2027-11");
  });

  it("finds the target in force this month, and those still to come", () => {
    const targets = [
      { measureCode: "A", fromMonth: "2026-10", value: 1 },
      { measureCode: "A", fromMonth: "2026-12", value: 2 },
      { measureCode: "A", fromMonth: "2027-02", value: 3 },
      { measureCode: "B", fromMonth: "2027-01", value: 4 },
    ];
    const current = currentTargets(targets, "2026-12");
    expect(current.get("A")?.value).toBe(2);
    expect(current.has("B")).toBe(false);
    expect(
      upcomingTargets(targets, "2026-12").map(({ value }) => value),
    ).toEqual([3, 4]);
  });
});
