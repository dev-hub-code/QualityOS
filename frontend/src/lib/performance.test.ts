import { describe, expect, it } from "vitest";
import {
  basisNote,
  formatFigure,
  monthLabel,
  splitMeasures,
  unitKey,
  unitLabel,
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
    const figure = { month: "2026-11", soFar: false, value: 50, basis: 4 };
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
