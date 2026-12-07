import type { DiscountLimit } from "@/lib/types";

const options = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }));

export const SOURCE_LABEL: Record<string, string> = {
  WEBSITE: "Website",
  REFERRAL: "Referral",
  EVENT: "Event",
  OUTBOUND: "Outbound",
  PARTNER: "Partner",
  OTHER: "Other",
};
export const SOURCE_OPTIONS = options(SOURCE_LABEL);

export const LEAD_STATUS_LABEL: Record<string, string> = {
  NEW: "New",
  CONTACTED: "Contacted",
  QUALIFIED: "Qualified",
  DISQUALIFIED: "Disqualified",
  CONVERTED: "Converted",
};
/** What a lead can be set to by hand; converting is its own step. */
export const LEAD_STATUS_OPTIONS = options(LEAD_STATUS_LABEL).filter(({ value }) => value !== "CONVERTED");

export const STAGE_LABEL: Record<string, string> = {
  PROSPECTING: "Prospecting",
  DEMO: "Demo",
  PROPOSAL: "Proposal",
  NEGOTIATION: "Negotiation",
  WON: "Won",
  LOST: "Lost",
};
/** A deal is won only by an accepted proposal. */
export const STAGE_OPTIONS = options(STAGE_LABEL).filter(({ value }) => value !== "WON");

export const ACTIVITY_LABEL: Record<string, string> = {
  CALL: "Call",
  EMAIL: "Email",
  MEETING: "Meeting",
  NOTE: "Note",
  STAGE: "Progress",
  OWNER: "Owner",
  PROPOSAL: "Proposal",
};
export const ACTIVITY_OPTIONS = options(ACTIVITY_LABEL).filter(({ value }) => ["CALL", "EMAIL", "MEETING", "NOTE"].includes(value));

export const PROPOSAL_STATUS_LABEL: Record<string, string> = {
  DRAFT: "Draft",
  PENDING_APPROVAL: "Waiting for approval",
  APPROVED: "Approved",
  REJECTED: "Discount refused",
  SENT: "Sent",
  ACCEPTED: "Accepted",
  DECLINED: "Declined",
  WITHDRAWN: "Withdrawn",
};

export function rupees(value: number | null | undefined): string {
  if (value === null || value === undefined) return "";
  return new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 2 }).format(value);
}

/** The price after the discount, as the database works it out. */
export function netPrice(listPrice: number, discountPercent: number): number {
  return Math.round(listPrice * (100 - discountPercent)) / 100;
}

/** Who must approve a discount under the current limits: the names of every rule it is above. */
export function approvalsNeeded(discountPercent: number, limits: DiscountLimit[]): string[] {
  return limits
    .filter((limit) => discountPercent > limit.abovePercent)
    .sort((a, b) => a.abovePercent - b.abovePercent)
    .map((limit) => limit.ruleName);
}

/** What the owner can do next with a proposal. */
export function nextSteps(status: string): { label: string; status?: string; submit?: boolean; revise?: boolean }[] {
  switch (status) {
    case "DRAFT":
    case "REJECTED":
      return [{ label: "Submit", submit: true }, { label: "Change", revise: true }, { label: "Withdraw", status: "WITHDRAWN" }];
    case "PENDING_APPROVAL":
      return [{ label: "Withdraw", status: "WITHDRAWN" }];
    case "APPROVED":
      return [{ label: "Mark sent", status: "SENT" }, { label: "Withdraw", status: "WITHDRAWN" }];
    case "SENT":
      return [
        { label: "Accepted", status: "ACCEPTED" },
        { label: "Declined", status: "DECLINED" },
        { label: "Withdraw", status: "WITHDRAWN" },
      ];
    default:
      return [];
  }
}
