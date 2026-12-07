import type { Approval, ApprovalStatus, Escalation } from "@/lib/types";

export const APPROVAL_STATUS_LABEL: Record<ApprovalStatus, string> = {
  PENDING: "Waiting",
  APPROVED: "Approved",
  REJECTED: "Rejected",
  WITHDRAWN: "Withdrawn",
};

/** "1 of 2 approvals", or the outcome once decided. */
export function progress(status: ApprovalStatus, approvals: number, needed: number): string {
  if (status !== "PENDING") return APPROVAL_STATUS_LABEL[status];
  return needed === 1 ? "Waiting for 1 approval" : `${approvals} of ${needed} approvals`;
}

/** Why someone looking at a request cannot decide it, or null when they can. */
export function whyNotDecide(approval: Pick<Approval, "status" | "access" | "mayDecide" | "selfApproval">): string | null {
  if (approval.mayDecide) return null;
  if (approval.status !== "PENDING") return null;
  if (approval.access === "ASKED") return "You asked for this, so someone else decides it.";
  if (approval.access === "DECIDE") return "You have already decided this request.";
  return "Your roles let you read this request, not decide it.";
}

const ACTION_LABEL = { APPROVED: "Approved", REJECTED: "Rejected", WITHDRAWN: "Withdrew the request" } as const;

export function actionLabel(action: keyof typeof ACTION_LABEL): string {
  return ACTION_LABEL[action];
}

/** Hours as a person would say them: "2 days", "1 day and 6 hours", "5 hours". */
export function hoursLabel(hours: number): string {
  const days = Math.floor(hours / 24);
  const rest = hours % 24;
  const part = (count: number, unit: string) => `${count} ${unit}${count === 1 ? "" : "s"}`;
  if (days === 0) return part(rest, "hour");
  return rest === 0 ? part(days, "day") : `${part(days, "day")} and ${part(rest, "hour")}`;
}

/** Where an escalation's subject is read. */
export function escalationHref(escalation: Pick<Escalation, "requestId" | "taskId" | "ticketId">): string {
  if (escalation.requestId) return `/platform/approvals/${escalation.requestId}`;
  if (escalation.ticketId) return `/platform/support/tickets/${escalation.ticketId}`;
  return `/platform/tasks/${escalation.taskId}`;
}

const ESCALATED: Record<Escalation["subject"], string> = {
  APPROVAL: "Approval",
  TASK: "Late task",
  TICKET: "Missed ticket target",
};

/** What was escalated, and how far up: "Late task T-000004, second level". */
export function escalationKind(escalation: Pick<Escalation, "subject" | "number" | "level">): string {
  const level = escalation.level > 1 ? `, ${escalation.level === 2 ? "second" : "third"} level` : "";
  return `${ESCALATED[escalation.subject]} ${escalation.number}${level}`;
}

/** A number of hours from a form, where blank means never. */
export const optionalHours = (value: unknown): number | null =>
  value === undefined || value === null || String(value).trim() === "" ? null : Number(value);
