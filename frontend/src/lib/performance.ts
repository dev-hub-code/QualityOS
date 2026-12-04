import type {
  PerformanceFigure,
  PerformanceMeasure,
  PerformanceUnit,
} from "@/lib/types";

const WHOLE = new Intl.NumberFormat("en-IN", { maximumFractionDigits: 0 });
const ONE_PLACE = new Intl.NumberFormat("en-IN", { maximumFractionDigits: 1 });
const RUPEES = new Intl.NumberFormat("en-IN", {
  style: "currency",
  currency: "INR",
  maximumFractionDigits: 0,
});

/** A figure as read: 12, 87.5%, 4.5 hours, 12 days, ₹1,20,000. Nothing to measure reads as a dash. */
export function formatFigure(
  unit: PerformanceMeasure["unit"],
  value: number | null,
): string {
  if (value === null) return "–";
  switch (unit) {
    case "COUNT":
      return WHOLE.format(value);
    case "PERCENT":
      return `${ONE_PLACE.format(value)}%`;
    case "HOURS":
      return `${ONE_PLACE.format(value)} ${value === 1 ? "hour" : "hours"}`;
    case "DAYS":
      return `${ONE_PLACE.format(value)} ${value === 1 ? "day" : "days"}`;
    case "RUPEES":
      return RUPEES.format(value);
  }
}

/** "2026-11" as "Nov 2026". */
export function monthLabel(month: string): string {
  const [year, number] = month.split("-").map(Number);
  return new Date(Date.UTC(year, number - 1, 1)).toLocaleDateString("en-IN", {
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  });
}

/** How a department or team is named in the choice of what to read. */
export function unitLabel(unit: PerformanceUnit): string {
  return unit.teamId
    ? `${unit.departmentName}: ${unit.teamName}`
    : unit.departmentName;
}

export function unitKey(
  unit: Pick<PerformanceUnit, "departmentId" | "teamId">,
): string {
  return unit.teamId
    ? `${unit.departmentId}/${unit.teamId}`
    : unit.departmentId;
}

/** A share or a median says how many records it is of; a count says nothing more. */
export function basisNote(figure: PerformanceFigure): string | null {
  return figure.basis === null ? null : `of ${WHOLE.format(figure.basis)}`;
}

/** The measures every department has, then the department's own. */
export function splitMeasures<T extends { measure: PerformanceMeasure }>(
  lines: readonly T[],
) {
  return {
    common: lines.filter(({ measure }) => measure.departmentCode === null),
    own: lines.filter(({ measure }) => measure.departmentCode !== null),
  };
}

/** "at least 5", "at most 2.5 hours", or "no target". */
export function targetText(
  unit: PerformanceMeasure["unit"],
  comparison: "AT_LEAST" | "AT_MOST" | "NONE" | null,
  value: number | null,
): string {
  if (!comparison || comparison === "NONE" || value === null)
    return "no target";
  return `${comparison === "AT_LEAST" ? "at least" : "at most"} ${formatFigure(unit, value)}`;
}

/** The months a target can start from: this one and the eleven after it, as "YYYY-MM". */
export function targetMonths(today: string): string[] {
  const [year, month] = today.split("-").map(Number);
  return Array.from({ length: 12 }, (_, index) => {
    const date = new Date(Date.UTC(year, month - 1 + index, 1));
    return `${date.getUTCFullYear()}-${String(date.getUTCMonth() + 1).padStart(2, "0")}`;
  });
}

/** The target in force for each measure this month: the latest set from this month or before. */
export function currentTargets<
  T extends { measureCode: string; fromMonth: string },
>(targets: readonly T[], month: string) {
  const current = new Map<string, T>();
  for (const target of [...targets].sort((a, b) =>
    a.fromMonth.localeCompare(b.fromMonth),
  )) {
    if (target.fromMonth <= month) current.set(target.measureCode, target);
  }
  return current;
}

/** Targets set to start after this month. */
export function upcomingTargets<T extends { fromMonth: string }>(
  targets: readonly T[],
  month: string,
) {
  return targets.filter((target) => target.fromMonth > month);
}
