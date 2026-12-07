import type { HealthLevel } from "@/lib/types";

export const HEALTH_PAGE_SIZE = 25;

export const LEVEL_LABEL: Record<HealthLevel, string> = {
  HEALTHY: "Healthy",
  WATCH: "Watch",
  AT_RISK: "At risk",
};

/** The status a badge is drawn for: red at risk, plain to watch, filled when healthy. */
export const LEVEL_BADGE: Record<HealthLevel, string> = {
  AT_RISK: "CRITICAL",
  WATCH: "WATCH",
  HEALTHY: "PASS",
};

export function healthListPath(level: string, search: string, followUp: string, page: number): string {
  const query = new URLSearchParams();
  if (level) query.set("level", level);
  if (search.trim()) query.set("q", search.trim());
  if (followUp) query.set("followUp", followUp);
  query.set("page", String(page));
  query.set("size", String(HEALTH_PAGE_SIZE));
  return `/platform/customer-health?${query}`;
}

/** "At risk since 3 Dec": how long it has been at this level. */
export function sinceText(level: HealthLevel, since: string): string {
  const day = new Date(since).toLocaleDateString("en-IN", { day: "numeric", month: "short", timeZone: "Asia/Kolkata" });
  return `${LEVEL_LABEL[level]} since ${day}`;
}
