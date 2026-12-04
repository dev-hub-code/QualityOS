/** Refunds, credit notes and plan changes held for a second person. */
export interface HeldAction {
  id: string;
  kind: "CREDIT_NOTE" | "REFUND_PAYMENT" | "PLAN_SAVE";
  subjectId: string;
  amount: number | null;
  summary: string;
  requestedBy: string;
  status: "WAITING" | "DONE" | "FAILED" | "REFUSED" | "WITHDRAWN";
  result: string | null;
  approvalId: string | null;
  approval: string | null;
  createdAt: string;
  resolvedAt: string | null;
}

export interface RefundLimit {
  amount: number;
  version: number;
}

/** What a held action came to, in words that do not rest on colour. */
export function heldStatusText(
  action: Pick<HeldAction, "status" | "approval" | "result">,
): string {
  const approval = action.approval ? ` (${action.approval})` : "";
  switch (action.status) {
    case "WAITING":
      return `Waiting for approval${approval}`;
    case "DONE":
      return action.result ? `Done: ${action.result}` : "Done";
    case "FAILED":
      return `Approved, but could not be done: ${action.result ?? "no reason given"}`;
    case "REFUSED":
      return `Refused${approval}`;
    case "WITHDRAWN":
      return `Withdrawn${approval}`;
  }
}

/** Those still waiting first, then the rest, newest first, as the server sends them. */
export function waitingFirst<T extends Pick<HeldAction, "status">>(
  actions: T[],
): T[] {
  return [
    ...actions.filter((a) => a.status === "WAITING"),
    ...actions.filter((a) => a.status !== "WAITING"),
  ];
}
