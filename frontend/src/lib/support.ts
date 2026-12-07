import type { SupportSla } from "@/lib/types";

export const TICKET_STATUS_LABEL: Record<string, string> = {
  OPEN: "Open",
  IN_PROGRESS: "In progress",
  WAITING_FOR_CUSTOMER: "Waiting for customer",
  RESOLVED: "Resolved",
  CLOSED: "Closed",
};

export const PRIORITY_LABEL: Record<string, string> = { URGENT: "Urgent", HIGH: "High", MEDIUM: "Medium", LOW: "Low" };
export const PRIORITY_OPTIONS = Object.entries(PRIORITY_LABEL).map(([value, label]) => ({ value, label }));

export const SEVERITY_LABEL: Record<string, string> = {
  BLOCKER: "Blocker: they cannot work",
  MAJOR: "Major: something important is broken",
  MINOR: "Minor: there is a way round it",
  QUESTION: "Question",
};
export const SEVERITY_OPTIONS = Object.entries(SEVERITY_LABEL).map(([value, label]) => ({ value, label }));

export const WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

/** Working minutes as a person would say them, counting a nine-hour working day: "1 day 2 h", "4 h", "45 min". */
export function workingTime(minutes: number): string {
  const days = Math.floor(minutes / 540);
  const hours = Math.floor((minutes % 540) / 60);
  const rest = minutes % 60;
  const parts = [days ? `${days} day${days === 1 ? "" : "s"}` : "", hours ? `${hours} h` : "", rest ? `${rest} min` : ""];
  return parts.filter(Boolean).join(" ") || "0 min";
}

export type SlaTone = "late" | "soon" | "fine" | "done" | "paused" | "none";

/** One clock in words, and how worried to be: late, due within an hour, on time, met, or stopped. */
export function clockState(
  due: string | null,
  metAt: string | null,
  breached: boolean,
  paused: boolean,
  now: Date = new Date(),
): { tone: SlaTone; text: string } {
  if (!due) return { tone: "none", text: "No target" };
  const when = new Date(due);
  const at = when.toLocaleString("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Kolkata" });
  if (metAt) return breached ? { tone: "late", text: `Met late, due ${at}` } : { tone: "done", text: `Met, due ${at}` };
  if (breached) return { tone: "late", text: `Late since ${at}` };
  if (paused) return { tone: "paused", text: "Stopped while waiting" };
  if (when.getTime() - now.getTime() <= 60 * 60_000) return { tone: "soon", text: `Due soon, ${at}` };
  return { tone: "fine", text: `Due ${at}` };
}

/** The clock that matters now: the first response until it is given, then the resolution. */
export function nextClock(sla: SupportSla, now: Date = new Date()) {
  if (sla.firstResponseDue && !sla.firstRespondedAt && !sla.resolvedAt) {
    return { name: "First response", ...clockState(sla.firstResponseDue, null, sla.firstResponseBreached, false, now) };
  }
  return {
    name: "Resolution",
    ...clockState(sla.resolutionDue, sla.resolvedAt, sla.resolutionBreached, sla.paused, now),
  };
}

export const TONE_CLASS: Record<SlaTone, string> = {
  late: "bg-red-100 text-red-800",
  soon: "bg-amber-100 text-amber-900",
  fine: "bg-slate-100 text-slate-700",
  done: "bg-emerald-100 text-emerald-800",
  paused: "bg-sky-100 text-sky-800",
  none: "bg-slate-100 text-slate-500",
};

const ACTIVITY: Record<string, string> = {
  TRIAGED: "Triaged",
  ASSIGNED: "Assigned",
  UNASSIGNED: "Unassigned",
  FIRST_RESPONSE_BREACHED: "Missed its first response time",
  RESOLUTION_BREACHED: "Missed its resolution time",
  FIRST_RESPONSE_AT_RISK: "Close to missing its first response time",
  RESOLUTION_AT_RISK: "Close to missing its resolution time",
};

/** A line of a ticket's history. */
export function describeTicketActivity(kind: string, detail: Record<string, unknown>): string {
  if (kind === "ASSIGNED") return `Given to ${String(detail.to)}${detail.from ? `, from ${String(detail.from)}` : ""}`;
  if (kind === "UNASSIGNED") return `Taken from ${String(detail.from)}`;
  if (kind === "TRIAGED") {
    const after = (detail.after ?? {}) as Record<string, string>;
    return `Triaged: ${PRIORITY_LABEL[after.priority] ?? after.priority} priority, ${
      (SEVERITY_LABEL[after.severity] ?? after.severity).split(":")[0].toLowerCase()
    }`;
  }
  return ACTIVITY[kind] ?? kind;
}
