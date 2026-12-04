import { describe, expect, it } from "vitest";
import {
  backtestText,
  canForecast,
  completeFilters,
  definitionOf,
  draftOf,
  forecastMarks,
  formatCell,
  lastTwelveMonths,
  opsFor,
  opsForColumn,
  pivot,
  points,
  scheduleText,
  seriesLabel,
  splitGroups,
} from "./datasets";
import type { DatasetColumn } from "./types";

const COLUMNS: DatasetColumn[] = [
  { name: "month", label: "Month", type: "MONTH", description: "" },
  { name: "organisation", label: "Organisation", type: "TEXT", description: "" },
  { name: "invoiced", label: "Invoiced", type: "NUMBER", description: "" },
];

describe("opsFor", () => {
  it("offers only comparisons that suit the column", () => {
    expect(opsFor("TEXT")).toContain("CONTAINS");
    expect(opsFor("TEXT")).not.toContain("GT");
    expect(opsFor("NUMBER")).toContain("GTE");
    expect(opsFor("BOOLEAN")).toEqual(["EQ"]);
  });
});

describe("draftOf and definitionOf", () => {
  it("starts a new report with every column, grouped by month when it groups", () => {
    const draft = draftOf(undefined, COLUMNS);
    expect(draft).toMatchObject({ mode: "ROWS", columns: ["month", "organisation", "invoiced"], groupBy: "month", fn: "COUNT" });
  });
  it("sends only what the chosen way uses, in the dataset's order, and drops unfinished filters", () => {
    const draft = {
      ...draftOf(undefined, COLUMNS),
      columns: ["invoiced", "month"],
      filters: [
        { column: "organisation", op: "CONTAINS" as const, value: " acme " },
        { column: "invoiced", op: "GT" as const, value: "" },
        { column: "invoiced", op: "EMPTY" as const, value: "ignored" },
      ],
    };
    expect(definitionOf(draft, COLUMNS)).toEqual({
      columns: ["month", "invoiced"],
      filters: [{ column: "organisation", op: "CONTAINS", value: "acme" }, { column: "invoiced", op: "EMPTY" }],
      chart: "NONE",
    });
    const grouped = { ...draft, mode: "GROUPED" as const, groupBy: "organisation", fn: "SUM" as const, measureColumn: "invoiced", chart: "LINE" as const };
    expect(definitionOf(grouped, COLUMNS)).toMatchObject({
      groupBy: "organisation",
      measure: { fn: "SUM", column: "invoiced" },
      // A line follows time; grouped by text it is drawn as bars.
      chart: "BAR",
    });
  });
  it("reopens a saved grouped report as it was", () => {
    const draft = draftOf({ groupBy: "month", measure: { fn: "AVG", column: "invoiced" }, chart: "LINE" }, COLUMNS);
    expect(draft).toMatchObject({ mode: "GROUPED", groupBy: "month", fn: "AVG", measureColumn: "invoiced", chart: "LINE" });
  });
});

describe("formatting", () => {
  it("shows figures, yes or no, and nothing as a dash", () => {
    expect(formatCell(1234567.5, "NUMBER")).toBe("12,34,567.5");
    expect(formatCell(true, "BOOLEAN")).toBe("Yes");
    expect(formatCell(null, "TEXT")).toBe("—");
    expect(points([["2026-01", 3], [null, null]], "MONTH")).toEqual([
      { label: "2026-01", value: 3, display: "3" },
      { label: "(empty)", value: 0, display: "—" },
    ]);
  });
  it("defaults to the twelve months to this one", () => {
    expect(lastTwelveMonths(new Date(2026, 11, 3))).toEqual({ from: "2026-01", to: "2026-12" });
  });
});

describe("segments", () => {
  it("offers segments only on the organisation, and only where segments may be used", () => {
    expect(opsForColumn("organisation", "TEXT", true)).toEqual(expect.arrayContaining(["IN_SEGMENT", "NOT_IN_SEGMENT"]));
    expect(opsForColumn("organisation", "TEXT", false)).not.toContain("IN_SEGMENT");
    expect(opsForColumn("plan", "TEXT", true)).not.toContain("IN_SEGMENT");
  });
  it("keeps only complete conditions, a segment's id among them", () => {
    expect(
      completeFilters(
        [
          { column: "organisation", op: "IN_SEGMENT", value: " id-1 " },
          { column: "organisation", op: "IN_SEGMENT", value: "" },
          { column: "_org", op: "NOT_EMPTY" },
        ],
        COLUMNS,
      ),
    ).toEqual([{ column: "organisation", op: "IN_SEGMENT", value: "id-1" }]);
  });
});

describe("forecasts", () => {
  const lineOfMonths = { ...draftOf(undefined, COLUMNS), mode: "GROUPED" as const, chart: "LINE" as const, forecastMonths: 3 };
  it("are offered on a line of the dataset's months only", () => {
    expect(canForecast(lineOfMonths, COLUMNS)).toBe(true);
    expect(canForecast({ ...lineOfMonths, chart: "BAR" }, COLUMNS)).toBe(false);
    expect(canForecast({ ...lineOfMonths, groupBy: "organisation" }, COLUMNS)).toBe(false);
  });
  it("are sent only when asked for and possible", () => {
    expect(definitionOf(lineOfMonths, COLUMNS)).toMatchObject({ groupBy: "month", chart: "LINE", forecastMonths: 3 });
    expect(definitionOf({ ...lineOfMonths, forecastMonths: 0 }, COLUMNS)).not.toHaveProperty("forecastMonths");
    expect(definitionOf({ ...lineOfMonths, chart: "BAR" }, COLUMNS)).not.toHaveProperty("forecastMonths");
    expect(draftOf({ groupBy: "month", chart: "LINE", forecastMonths: 6 }, COLUMNS).forecastMonths).toBe(6);
  });
  it("are marked with their range and say how far off they were", () => {
    const forecast = {
      method: "LINEAR_TREND" as const,
      months: 1,
      basedOn: 8,
      firstMonth: "2026-01",
      lastMonth: "2026-08",
      points: [{ month: "2026-09", value: 26, low: 20.5, high: 31.5 }],
      backtestError: 12.5,
      partialMonth: null,
      note: null,
    };
    expect(forecastMarks(forecast)).toEqual([{ label: "2026-09", value: 26, low: 20.5, high: 31.5, display: "26 (20.5 to 31.5)" }]);
    expect(backtestText(forecast)).toContain("off by 12.5%");
    expect(backtestText({ ...forecast, backtestError: null })).toContain("cannot be measured");
  });
});

describe("splits", () => {
  it("sends a split only when it is another column, and then offers no forecast", () => {
    const draft = { ...draftOf(undefined, COLUMNS), mode: "GROUPED" as const, chart: "LINE" as const, forecastMonths: 3 };
    expect(definitionOf({ ...draft, splitBy: "organisation" }, COLUMNS)).toMatchObject({ splitBy: "organisation" });
    expect(definitionOf({ ...draft, splitBy: "organisation" }, COLUMNS).forecastMonths).toBeUndefined();
    expect(definitionOf({ ...draft, splitBy: "month" }, COLUMNS).splitBy).toBeUndefined();
    expect(definitionOf({ ...draft, splitBy: "gone" }, COLUMNS).splitBy).toBeUndefined();
    expect(canForecast({ ...draft, splitBy: "organisation" }, COLUMNS)).toBe(false);
    expect(definitionOf({ ...draft, splitBy: "" }, COLUMNS).forecastMonths).toBe(3);
  });

  it("names the rest and empty values, and lays out the chart's groups", () => {
    expect(seriesLabel({ value: null, other: true }, "TEXT")).toBe("All others");
    expect(seriesLabel({ value: null, other: false }, "TEXT")).toBe("(empty)");
    expect(
      splitGroups({
        series: [
          { value: "A", other: false },
          { value: "B", other: false },
        ],
        chartRows: [
          ["2026-01", 0, 5],
          ["2026-01", 1, null],
          ["2026-02", 1, "7.5"],
        ],
      }),
    ).toEqual([
      { group: "2026-01", values: [5, null] },
      { group: "2026-02", values: [null, 7.5] },
    ]);
  });

  it("puts split values across when there are at most eight", () => {
    const rows = [
      ["2026-01", "A", 1],
      ["2026-01", "B", 2],
      ["2026-02", "B", 3],
    ];
    expect(pivot(rows)).toEqual({
      splits: ["A", "B"],
      rows: [
        { group: "2026-01", values: [1, 2] },
        { group: "2026-02", values: [null, 3] },
      ],
    });
    expect(pivot(Array.from({ length: 9 }, (_, index) => ["2026-01", `S${index}`, index]))).toBeNull();
  });
});

describe("schedules", () => {
  it("says when a schedule runs and what it covers", () => {
    expect(scheduleText({ frequency: "WEEKLY", months: 1 })).toBe(
      "Weekly, on Mondays at 9:00 am India time, covering the last complete month",
    );
    expect(scheduleText({ frequency: "MONTHLY", months: 3 })).toBe(
      "Monthly, on the 1st at 9:00 am India time, covering the last 3 complete months",
    );
  });
});
