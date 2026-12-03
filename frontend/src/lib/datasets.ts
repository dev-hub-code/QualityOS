import type {
  DatasetAccessStatus,
  DatasetColumn,
  DatasetColumnType,
  FilterOp,
  MeasureFn,
  ReportCell,
  ReportChart,
  ReportDefinition,
  ReportFilter,
} from "@/lib/types";

export const ANALYTICS = "/control-center/analytics";

export const OP_LABEL: Record<FilterOp, string> = {
  EQ: "is",
  NE: "is not",
  GT: "is more than",
  GTE: "is at least",
  LT: "is less than",
  LTE: "is at most",
  CONTAINS: "contains",
  EMPTY: "is empty",
  NOT_EMPTY: "is not empty",
};

/** The comparisons that make sense for a column: text is searched, numbers and time are ordered, yes or no is either. */
export function opsFor(type: DatasetColumnType): FilterOp[] {
  if (type === "BOOLEAN") return ["EQ"];
  if (type === "TEXT") return ["EQ", "NE", "CONTAINS", "EMPTY", "NOT_EMPTY"];
  return ["EQ", "NE", "GT", "GTE", "LT", "LTE", "EMPTY", "NOT_EMPTY"];
}

export const needsValue = (op: FilterOp) => op !== "EMPTY" && op !== "NOT_EMPTY";

export const MEASURE_LABEL: Record<MeasureFn, string> = {
  COUNT: "Count rows",
  SUM: "Add up",
  AVG: "Average",
  MIN: "Lowest",
  MAX: "Highest",
};

export const ACCESS_STATUS_LABEL: Record<DatasetAccessStatus, string> = {
  REQUESTED: "Waiting for the owner",
  OPEN: "Open",
  REFUSED: "Refused",
  CLOSED: "Closed",
};

/** What the report builder edits: both ways of showing a dataset, so switching between them loses nothing. */
export interface Draft {
  mode: "ROWS" | "GROUPED";
  columns: string[];
  filters: ReportFilter[];
  groupBy: string;
  fn: MeasureFn;
  measureColumn: string;
  chart: ReportChart;
}

export function draftOf(definition: ReportDefinition | undefined, columns: readonly DatasetColumn[]): Draft {
  const grouped = Boolean(definition?.groupBy);
  return {
    mode: grouped ? "GROUPED" : "ROWS",
    columns: definition?.columns?.length ? [...definition.columns] : columns.map(({ name }) => name),
    filters: definition?.filters ? definition.filters.map((filter) => ({ ...filter })) : [],
    groupBy: definition?.groupBy ?? columns.find(({ type }) => type === "MONTH")?.name ?? columns[0]?.name ?? "",
    fn: definition?.measure?.fn ?? "COUNT",
    measureColumn: definition?.measure?.column ?? "",
    chart: definition?.chart ?? (grouped ? "BAR" : "NONE"),
  };
}

/** The definition the server is sent: only what the chosen way of showing uses, and only filters that are complete. */
export function definitionOf(draft: Draft, columns: readonly DatasetColumn[]): ReportDefinition {
  const known = new Set(columns.map(({ name }) => name));
  const filters = draft.filters
    .filter(({ column, op, value }) => known.has(column) && (!needsValue(op) || (value ?? "").trim() !== ""))
    .map(({ column, op, value }) => (needsValue(op) ? { column, op, value: (value ?? "").trim() } : { column, op }));
  if (draft.mode === "ROWS") {
    return { columns: columns.map(({ name }) => name).filter((name) => draft.columns.includes(name)), filters, chart: "NONE" };
  }
  const column = draft.fn === "COUNT" ? null : draft.measureColumn || null;
  const type = columns.find(({ name }) => name === draft.groupBy)?.type;
  const chart = draft.chart === "LINE" && type !== "MONTH" && type !== "DATE" ? "BAR" : draft.chart;
  return { filters, groupBy: draft.groupBy, measure: { fn: draft.fn, column }, chart };
}

/** Months as the month inputs give them, YYYY-MM, sent as their first days. */
export const monthStart = (month: string) => `${month}-01`;

export function lastTwelveMonths(today = new Date()): { from: string; to: string } {
  const month = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}`;
  return { from: month(new Date(today.getFullYear(), today.getMonth() - 11, 1)), to: month(today) };
}

export function formatCell(value: ReportCell, type: DatasetColumnType): string {
  if (value === null || value === "") return "—";
  if (type === "BOOLEAN") return value === true || value === "true" ? "Yes" : "No";
  if (type === "NUMBER") return Number(value).toLocaleString("en-IN", { maximumFractionDigits: 2 });
  return String(value);
}

/** A grouped result as labelled points, for a bar or a line. An empty group is named, and a missing figure is 0. */
export function points(rows: readonly ReportCell[][], type: DatasetColumnType): { label: string; value: number; display: string }[] {
  return rows.map(([group, value]) => ({
    label: group === null || group === "" ? "(empty)" : formatCell(group, type),
    value: value === null ? 0 : Number(value),
    display: formatCell(value, "NUMBER"),
  }));
}
