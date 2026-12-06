import type { PrivilegedRoleItem } from "@/lib/types";

const DAY = 24 * 60 * 60 * 1000;

/** Whole days left, rounded up, so that a role ending later today has 1 day left. */
export function daysLeft(expiresAt: string, now: Date = new Date()) {
  return Math.max(0, Math.ceil((new Date(expiresAt).getTime() - now.getTime()) / DAY));
}

/** What to say about a privileged role's standing. */
export function standing(item: PrivilegedRoleItem, now: Date = new Date()) {
  if (!item.id) return `Waiting for approval, ${item.waitingApproval}`;
  const left = item.expiresAt ? daysLeft(item.expiresAt, now) : null;
  const ends = left === null ? "Held until taken away" : left === 1 ? "Ends in 1 day" : `Ends in ${left} days`;
  return item.waitingKind === "RENEW" ? `${ends}; renewal waiting, ${item.waitingApproval}` : ends;
}

/** Ends within 14 days: the holder and the Super Admins have been told. */
export function endingSoon(item: PrivilegedRoleItem, now: Date = new Date()) {
  return item.expiresAt !== null && daysLeft(item.expiresAt, now) <= 14;
}
