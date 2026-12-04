import { describe, expect, it } from "vitest";
import { daysLeft, endingSoon, standing } from "./privileged-roles";
import type { PrivilegedRoleItem } from "./types";

const NOW = new Date("2026-12-04T10:00:00Z");
const held = (expiresAt: string | null, waiting: Partial<PrivilegedRoleItem> = {}): PrivilegedRoleItem => ({
  id: "a",
  employeeId: "e",
  employeeName: "Asha",
  roleCode: "BILLING_ADMIN",
  roleName: "Billing Admin",
  scope: "ORGANISATION",
  grantedAt: "2026-10-01T00:00:00Z",
  expiresAt,
  waitingKind: null,
  waitingApprovalId: null,
  waitingApproval: null,
  ...waiting,
});

describe("privileged roles held for a time", () => {
  it("counts whole days left, rounding up and never below nothing", () => {
    expect(daysLeft("2026-12-04T12:00:00Z", NOW)).toBe(1);
    expect(daysLeft("2026-12-18T10:00:00Z", NOW)).toBe(14);
    expect(daysLeft("2026-12-01T00:00:00Z", NOW)).toBe(0);
  });

  it("says how a role stands", () => {
    expect(standing(held("2026-12-04T12:00:00Z"), NOW)).toBe("Ends in 1 day");
    expect(standing(held("2027-01-03T10:00:00Z"), NOW)).toBe("Ends in 30 days");
    expect(standing(held(null), NOW)).toBe("Held until taken away");
    expect(
      standing(held("2027-01-03T10:00:00Z", { waitingKind: "RENEW", waitingApproval: "A-000012" }), NOW),
    ).toBe("Ends in 30 days; renewal waiting, A-000012");
    expect(standing(held(null, { id: null, waitingKind: "GRANT", waitingApproval: "A-000013" }), NOW)).toBe(
      "Waiting for approval, A-000013",
    );
  });

  it("marks a role ending within 14 days", () => {
    expect(endingSoon(held("2026-12-18T10:00:00Z"), NOW)).toBe(true);
    expect(endingSoon(held("2026-12-19T10:00:00Z"), NOW)).toBe(false);
    expect(endingSoon(held(null), NOW)).toBe(false);
  });
});
