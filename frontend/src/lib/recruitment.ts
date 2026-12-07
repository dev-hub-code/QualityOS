const options = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }));

export const OPENING_STATUS_LABEL: Record<string, string> = {
  PENDING_APPROVAL: "Waiting for approval",
  OPEN: "Open",
  REJECTED: "Not approved",
  FILLED: "Filled",
  CANCELLED: "Cancelled",
};

export const STAGES = ["APPLIED", "SCREENING", "INTERVIEW", "OFFER", "HIRED"] as const;

export const STAGE_LABEL: Record<string, string> = {
  APPLIED: "Applied",
  SCREENING: "Screening",
  INTERVIEW: "Interview",
  OFFER: "Offer",
  HIRED: "Hired",
  REJECTED: "Turned down",
  WITHDRAWN: "Withdrew",
};
/** Stages a recruiter sets by hand: an offer and hiring come only from an offer. */
export const MOVE_OPTIONS = options(STAGE_LABEL).filter(({ value }) => ["APPLIED", "SCREENING", "INTERVIEW", "REJECTED", "WITHDRAWN"].includes(value));

export const CANDIDATE_SOURCE_LABEL: Record<string, string> = {
  REFERRAL: "Referral",
  JOB_BOARD: "Job board",
  WEBSITE: "Our website",
  AGENCY: "Agency",
  CAMPUS: "Campus",
  OTHER: "Other",
};
export const CANDIDATE_SOURCE_OPTIONS = options(CANDIDATE_SOURCE_LABEL);

export const MODE_LABEL: Record<string, string> = { ONSITE: "On site", VIDEO: "Video", PHONE: "Phone" };
export const MODE_OPTIONS = options(MODE_LABEL);

export const RECOMMENDATION_LABEL: Record<string, string> = {
  STRONG_YES: "Strong hire",
  YES: "Hire",
  NO: "No hire",
  STRONG_NO: "Strong no hire",
};
export const RECOMMENDATION_OPTIONS = options(RECOMMENDATION_LABEL);

export const OFFER_STATUS_LABEL: Record<string, string> = {
  PENDING_APPROVAL: "Above budget: waiting for approval",
  APPROVED: "Approved: ready to give",
  REFUSED: "Not approved",
  ACCEPTED: "Accepted",
  DECLINED: "Declined",
  WITHDRAWN: "Withdrawn",
};

/** "₹12,00,000" in Indian grouping, whole rupees. */
export function rupees(value: number): string {
  return `₹${Math.round(value).toLocaleString("en-IN")}`;
}

/** "₹6,00,000 to ₹15,00,000" or "up to ₹15,00,000". */
export function budget(min: number | null, max: number): string {
  return min === null ? `up to ${rupees(max)}` : `${rupees(min)} to ${rupees(max)}`;
}

/** How many candidates are at each stage still in progress, in pipeline order, for a summary line. */
export function pipeline(stages: string[]): [string, number][] {
  return STAGES.map((stage) => [stage, stages.filter((value) => value === stage).length]);
}
