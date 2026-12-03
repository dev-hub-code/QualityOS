import { describe, expect, it } from "vitest";
import { definitionOf, draftOf, formatCell, lastTwelveMonths, opsFor, points } from "./datasets";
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
