const options = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }));

export const INCIDENT_SEVERITY_LABEL: Record<string, string> = {
  SEV1: "Sev 1: critical",
  SEV2: "Sev 2: major",
  SEV3: "Sev 3: minor",
  SEV4: "Sev 4: low",
};
export const INCIDENT_SEVERITY_OPTIONS = options(INCIDENT_SEVERITY_LABEL);

export const INCIDENT_STATUS_LABEL: Record<string, string> = {
  OPEN: "Open",
  INVESTIGATING: "Investigating",
  CONTAINED: "Contained",
  RESOLVED: "Resolved",
  CLOSED: "Closed",
};
export const INCIDENT_STATUS_OPTIONS = options(INCIDENT_STATUS_LABEL);

export const INCIDENT_CATEGORY_LABEL: Record<string, string> = {
  UNAUTHORISED_ACCESS: "Unauthorised access",
  DATA_EXPOSURE: "Data exposed",
  MALWARE: "Malware",
  PHISHING: "Phishing",
  AVAILABILITY: "Outage or attack on availability",
  LOST_DEVICE: "Lost or stolen device",
  OTHER: "Other",
};
export const INCIDENT_CATEGORY_OPTIONS = options(INCIDENT_CATEGORY_LABEL);

export const VULNERABILITY_SEVERITY_LABEL: Record<string, string> = {
  CRITICAL: "Critical",
  HIGH: "High",
  MEDIUM: "Medium",
  LOW: "Low",
};
export const VULNERABILITY_SEVERITY_OPTIONS = options(VULNERABILITY_SEVERITY_LABEL);

export const VULNERABILITY_STATUS_LABEL: Record<string, string> = {
  OPEN: "Open",
  IN_PROGRESS: "Being fixed",
  FIXED: "Fixed",
  ACCEPTED: "Risk accepted",
  FALSE_POSITIVE: "Not a vulnerability",
};
/** Accepted comes only from an approved exception, so it is never chosen. */
export const VULNERABILITY_STATUS_OPTIONS = options(VULNERABILITY_STATUS_LABEL).filter(({ value }) => value !== "ACCEPTED");

export const SOURCE_LABEL: Record<string, string> = {
  SCAN: "Scan",
  PENTEST: "Penetration test",
  REPORT: "Reported to us",
  ADVISORY: "Advisory",
  OTHER: "Other",
};
export const SOURCE_OPTIONS = options(SOURCE_LABEL);

export const EXCEPTION_STATUS_LABEL: Record<string, string> = {
  PENDING: "Risk exception waiting for approval",
  APPROVED: "Risk accepted",
  REJECTED: "Risk exception refused",
  WITHDRAWN: "Risk exception withdrawn",
  EXPIRED: "Accepted risk lapsed",
};

/** Whole days from today until a "yyyy-mm-dd" day, negative once it has passed. */
export function daysUntil(day: string, today: string): number {
  return Math.round((Date.parse(`${day}T00:00:00Z`) - Date.parse(`${today}T00:00:00Z`)) / 86_400_000);
}

/** "Due in 5 days", "Due today", "3 days late". */
export function dueLabel(day: string, today: string): string {
  const days = daysUntil(day, today);
  if (days === 0) return "Due today";
  if (days > 0) return `Due in ${days} day${days === 1 ? "" : "s"}`;
  return `${-days} day${days === -1 ? "" : "s"} late`;
}

/** Share of an access review's lines decided, as a whole percentage. */
export function progress(decided: number, items: number): number {
  return items === 0 ? 100 : Math.floor((decided / items) * 100);
}

export const SIGN_IN_OUTCOME_LABEL: Record<string, string> = {
  SUCCESS: "Signed in",
  WRONG_PASSWORD: "Wrong password",
  WRONG_CODE: "Wrong code",
  LOCKED: "Refused: locked",
  DISABLED: "Refused: disabled",
  UNKNOWN_ACCOUNT: "No such account",
};

export const SIGN_IN_FILTER_OPTIONS = [
  { value: "", label: "Every sign-in" },
  { value: "FAILED", label: "Failed" },
  { value: "SUCCESS", label: "Signed in" },
];

export const ALERT_RULE_LABEL: Record<string, string> = {
  NEW_DEVICE: "Operator somewhere new",
  NO_SECOND_FACTOR: "Operator without an authenticator",
  ACCOUNT_LOCKED: "Account locked",
  STUFFING: "One address, many accounts",
};

export const ALERT_STATUS_LABEL: Record<string, string> = {
  OPEN: "Open",
  ACKNOWLEDGED: "Acknowledged",
  DISMISSED: "Dismissed",
  ESCALATED: "Made an incident",
};

/** How a sign-in reads in a list: its outcome, and whether it locked the account or used an authenticator. */
export function signInSummary(outcome: string, secondFactor: boolean, lockedAccount: boolean): string {
  const label = SIGN_IN_OUTCOME_LABEL[outcome] ?? outcome;
  if (lockedAccount) return `${label}, account locked`;
  if (outcome === "SUCCESS") return secondFactor ? `${label} with authenticator` : label;
  return label;
}
