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
  ReportForecast,
  ReportSchedule,
  ReportSeries,
  DatasetReportResult,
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
  IN_SEGMENT: "is in segment",
  NOT_IN_SEGMENT: "is not in segment",
};

/** Every dataset names its organisations here, and only here can a segment be used. */
export const ORGANISATION = "organisation";
/** Every dataset's month; a forecast follows it. */
export const MONTH = "month";

export const isSegmentOp = (op: FilterOp) => op === "IN_SEGMENT" || op === "NOT_IN_SEGMENT";

/** The comparisons that make sense for a column: text is searched, numbers and time are ordered, yes or no is either. */
export function opsFor(type: DatasetColumnType): FilterOp[] {
  if (type === "BOOLEAN") return ["EQ"];
  if (type === "TEXT") return ["EQ", "NE", "CONTAINS", "EMPTY", "NOT_EMPTY"];
  return ["EQ", "NE", "GT", "GTE", "LT", "LTE", "EMPTY", "NOT_EMPTY"];
}

/** A report's conditions may also put the organisation in or out of a segment; a segment's own may not. */
export function opsForColumn(column: string, type: DatasetColumnType, segments: boolean): FilterOp[] {
  const ops = opsFor(type);
  return segments && column === ORGANISATION ? [...ops, "IN_SEGMENT", "NOT_IN_SEGMENT"] : ops;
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
  /** Months to forecast; 0 for none. */
  forecastMonths: number;
  /** A second column to split each figure by; empty for none. */
  splitBy: string;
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
    forecastMonths: definition?.forecastMonths ?? 0,
    splitBy: definition?.splitBy ?? "",
  };
}

/** The definition the server is sent: only what the chosen way of showing uses, and only filters that are complete. */
export function definitionOf(draft: Draft, columns: readonly DatasetColumn[]): ReportDefinition {
  const filters = completeFilters(draft.filters, columns);
  if (draft.mode === "ROWS") {
    return { columns: columns.map(({ name }) => name).filter((name) => draft.columns.includes(name)), filters, chart: "NONE" };
  }
  const column = draft.fn === "COUNT" ? null : draft.measureColumn || null;
  const type = columns.find(({ name }) => name === draft.groupBy)?.type;
  const chart = draft.chart === "LINE" && type !== "MONTH" && type !== "DATE" ? "BAR" : draft.chart;
  const splitBy = splitOf(draft, columns);
  const forecast = canForecast({ ...draft, chart }, columns) && draft.forecastMonths > 0;
  return {
    filters,
    groupBy: draft.groupBy,
    measure: { fn: draft.fn, column },
    chart,
    ...(splitBy ? { splitBy } : {}),
    ...(forecast ? { forecastMonths: Math.min(12, Math.round(draft.forecastMonths)) } : {}),
  };
}

/** Only conditions that are complete, on columns the dataset has, with their values trimmed. */
export function completeFilters(filters: readonly ReportFilter[], columns: readonly DatasetColumn[]): ReportFilter[] {
  const known = new Set(columns.map(({ name }) => name));
  return filters
    .filter(({ column, op, value }) => known.has(column) && (!needsValue(op) || (value ?? "").trim() !== ""))
    .map(({ column, op, value }) => (needsValue(op) ? { column, op, value: (value ?? "").trim() } : { column, op }));
}

/** The split column, when there is one: a column of the dataset other than the one grouped by. */
function splitOf(draft: Pick<Draft, "groupBy" | "splitBy">, columns: readonly DatasetColumn[]): string | null {
  return draft.splitBy && draft.splitBy !== draft.groupBy && columns.some(({ name }) => name === draft.splitBy)
    ? draft.splitBy
    : null;
}

/** A forecast carries on one line of the dataset's own months, not split. */
export function canForecast(
  draft: Pick<Draft, "mode" | "groupBy" | "chart"> & Partial<Pick<Draft, "splitBy">>,
  columns: readonly DatasetColumn[],
): boolean {
  return (
    draft.mode === "GROUPED" &&
    !splitOf({ groupBy: draft.groupBy, splitBy: draft.splitBy ?? "" }, columns) &&
    draft.chart === "LINE" &&
    draft.groupBy === MONTH &&
    columns.some(({ name, type }) => name === MONTH && type === "MONTH")
  );
}

/** A forecast's months as marks for its chart. */
export function forecastMarks(forecast: ReportForecast) {
  return forecast.points.map((point) => ({
    label: point.month,
    value: Number(point.value),
    low: Number(point.low),
    high: Number(point.high),
    display: `${formatCell(point.value, "NUMBER")} (${formatCell(point.low, "NUMBER")} to ${formatCell(point.high, "NUMBER")})`,
  }));
}

/** What a forecast's back-test says, in words. */
export function backtestText(forecast: ReportForecast): string {
  if (forecast.backtestError === null) return "Its error over the last three known months cannot be measured: they were all 0.";
  return `Tested on the last three known months, fitted without them: off by ${formatCell(forecast.backtestError, "NUMBER")}% of what happened.`;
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

/** A split value as shown: the rest together, or an empty value, are named. */
export function seriesLabel(series: ReportSeries, type: DatasetColumnType): string {
  if (series.other) return "All others";
  return series.value === null || series.value === "" ? "(empty)" : formatCell(series.value, type);
}

/** A split chart's groups, in the result's order, each with its figure for every series; a missing figure is null. */
export function splitGroups(result: Pick<DatasetReportResult, "chartRows" | "series">): { group: ReportCell; values: (number | null)[] }[] {
  const count = result.series?.length ?? 0;
  const groups = new Map<string, { group: ReportCell; values: (number | null)[] }>();
  for (const [group, index, value] of result.chartRows ?? []) {
    const key = String(group ?? "");
    if (!groups.has(key)) groups.set(key, { group, values: Array<number | null>(count).fill(null) });
    groups.get(key)!.values[index] = value === null ? null : Number(value);
  }
  return [...groups.values()];
}

/**
 * A split table, across: one row for each group and a column for each split value, when there are at most eight;
 * otherwise null, and the table lists each pair on its own row.
 */
export function pivot(rows: readonly ReportCell[][]): { splits: ReportCell[]; rows: { group: ReportCell; values: ReportCell[] }[] } | null {
  const splits: ReportCell[] = [];
  const keys: string[] = [];
  for (const [, split] of rows) {
    const key = String(split ?? "");
    if (!keys.includes(key)) {
      keys.push(key);
      splits.push(split);
    }
  }
  if (keys.length > 8) return null;
  const groups = new Map<string, { group: ReportCell; values: ReportCell[] }>();
  for (const [group, split, value] of rows) {
    const key = String(group ?? "");
    if (!groups.has(key)) groups.set(key, { group, values: Array<ReportCell>(keys.length).fill(null) });
    groups.get(key)!.values[keys.indexOf(String(split ?? ""))] = value;
  }
  return { splits, rows: [...groups.values()] };
}

/** When a schedule runs and what each run covers, in words. */
export function scheduleText(schedule: Pick<ReportSchedule, "frequency" | "months">): string {
  if (schedule.frequency === "WEEKLY") return "Weekly, on Mondays at 9:00 am India time, covering the last complete month";
  const months = schedule.months === 1 ? "the last complete month" : `the last ${schedule.months} complete months`;
  return `Monthly, on the 1st at 9:00 am India time, covering ${months}`;
}
