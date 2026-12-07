const options = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }));

export const LEAVE_STATUS_LABEL: Record<string, string> = {
  PENDING: "Waiting",
  APPROVED: "Approved",
  REJECTED: "Refused",
  CANCELLED: "Cancelled",
};

export const DOCUMENT_KIND_LABEL: Record<string, string> = {
  OFFER_LETTER: "Offer letter",
  CONTRACT: "Contract",
  ID_PROOF: "Proof of identity",
  ADDRESS_PROOF: "Proof of address",
  EDUCATION: "Education",
  OTHER: "Other",
};
export const DOCUMENT_KIND_OPTIONS = options(DOCUMENT_KIND_LABEL);

export const ATTENDANCE_LABEL: Record<string, string> = {
  PRESENT: "Present",
  LEAVE: "On leave",
  HOLIDAY: "Holiday",
  WEEKEND: "Weekend",
  ABSENT: "Absent",
  TODAY: "Not checked in",
  FUTURE: "",
  BEFORE_JOINING: "",
};

export const ATTENDANCE_TONE: Record<string, string> = {
  PRESENT: "bg-emerald-100 text-emerald-900",
  LEAVE: "bg-sky-100 text-sky-900",
  HOLIDAY: "bg-violet-100 text-violet-900",
  WEEKEND: "bg-muted text-muted-foreground",
  ABSENT: "bg-red-100 text-red-900",
  TODAY: "bg-amber-100 text-amber-900",
  FUTURE: "text-muted-foreground",
  BEFORE_JOINING: "text-muted-foreground",
};

/** "7 h 05 m"; nothing while still checked in. */
export function worked(minutes: number | null): string {
  if (minutes === null || minutes === undefined) return "";
  return `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, "0")} m`;
}

/** The first day of the month `by` months from the one `month` is in, as YYYY-MM-01. */
export function shiftMonth(month: string, by: number): string {
  const [year, number] = month.split("-").map(Number);
  const total = year * 12 + (number - 1) + by;
  return `${Math.floor(total / 12)}-${String((total % 12) + 1).padStart(2, "0")}-01`;
}

/** Today in India, as YYYY-MM-DD. */
export function indiaToday(now: Date = new Date()): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Kolkata" }).format(now);
}

/** "3 days, 8 to 10 Mar" or "half a day, 8 Mar". */
export function leaveSpan(startsOn: string, endsOn: string, days: number): string {
  const day = (value: string) => new Date(`${value}T00:00:00`).toLocaleDateString("en-IN", { day: "numeric", month: "short" });
  const amount = days === 0.5 ? "half a day" : `${days} day${days === 1 ? "" : "s"}`;
  return startsOn === endsOn ? `${amount}, ${day(startsOn)}` : `${amount}, ${day(startsOn)} to ${day(endsOn)}`;
}
