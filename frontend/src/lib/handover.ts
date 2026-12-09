import type { OpenWork } from "@/lib/types";

export const WORK_KIND_LABEL: Record<OpenWork["kind"], string> = {
  TASK: "Tasks",
  TICKET: "Tickets",
  LEAD: "Leads",
  DEAL: "Deals",
  VULNERABILITY: "Vulnerabilities",
  INCIDENT: "Incidents",
  OPENING: "Openings they hire for",
  INTERVIEW: "Interviews to give",
  ESCALATION: "Escalations waiting on them",
  ARTICLE: "Help articles they look after",
  CUSTOMER_FOLLOW_UP: "Customers they follow up",
};

/** Who may take each kind over, said before choosing. */
export const WORK_KIND_TAKER: Partial<Record<OpenWork["kind"], string>> = {
  TICKET: "someone who works on support",
  LEAD: "someone in sales",
  DEAL: "someone in sales",
  VULNERABILITY: "someone in security",
  INCIDENT: "someone in security",
  ARTICLE: "someone who works on support",
  CUSTOMER_FOLLOW_UP: "someone who may see customers",
};

/** Open work grouped by kind, in the order the labels are listed. */
export function groupWork(work: readonly OpenWork[]) {
  return (Object.keys(WORK_KIND_LABEL) as OpenWork["kind"][])
    .map((kind) => ({ kind, label: WORK_KIND_LABEL[kind], items: work.filter((item) => item.kind === kind) }))
    .filter(({ items }) => items.length > 0);
}
