import type { OrganisationClosure } from "./types";

const DAY = 86_400_000;

/** Whole days until its data is erased, never below 0. */
export function daysUntilErased(
  closure: OrganisationClosure,
  now: Date = new Date(),
): number {
  return Math.max(
    0,
    Math.ceil((Date.parse(closure.eraseAfter) - now.getTime()) / DAY),
  );
}

/** What closing it means now, in words. */
export function closureText(
  closure: OrganisationClosure,
  now: Date = new Date(),
): string {
  if (closure.erasedAt) {
    return "Its data has been erased. Only its billing records are kept.";
  }
  const days = daysUntilErased(closure, now);
  const when =
    days === 0
      ? "at the next run of the erasure job"
      : days === 1
        ? "in 1 day"
        : `in ${days} days`;
  return `Members cannot sign in. Its data is erased ${when}, keeping only its billing records, unless it is reopened first.`;
}
