import { describe, expect, it } from "vitest";
import { escalationHref, hoursLabel, progress, whyNotDecide } from "@/lib/decisions";

describe("progress", () => {
  it("counts approvals while waiting and names the outcome after", () => {
    expect(progress("PENDING", 0, 1)).toBe("Waiting for 1 approval");
    expect(progress("PENDING", 1, 2)).toBe("1 of 2 approvals");
    expect(progress("APPROVED", 2, 2)).toBe("Approved");
    expect(progress("WITHDRAWN", 0, 2)).toBe("Withdrawn");
  });
});

describe("whyNotDecide", () => {
  const base = { status: "PENDING" as const, selfApproval: false };

  it("says nothing to whoever may decide, or once it is decided", () => {
    expect(whyNotDecide({ ...base, access: "DECIDE", mayDecide: true })).toBeNull();
    expect(whyNotDecide({ ...base, status: "APPROVED", access: "ASKED", mayDecide: false })).toBeNull();
  });

  it("tells whoever asked that someone else decides", () => {
    expect(whyNotDecide({ ...base, access: "ASKED", mayDecide: false })).toMatch(/someone else/);
  });

  it("tells an approver they already have, and a reader they only read", () => {
    expect(whyNotDecide({ ...base, access: "DECIDE", mayDecide: false })).toMatch(/already/);
    expect(whyNotDecide({ ...base, access: "VIEW", mayDecide: false })).toMatch(/read/);
  });
});

describe("hoursLabel", () => {
  it("speaks in days and hours", () => {
    expect(hoursLabel(1)).toBe("1 hour");
    expect(hoursLabel(5)).toBe("5 hours");
    expect(hoursLabel(24)).toBe("1 day");
    expect(hoursLabel(48)).toBe("2 days");
    expect(hoursLabel(30)).toBe("1 day and 6 hours");
  });
});

describe("escalationHref", () => {
  it("links to the request or the task", () => {
    expect(escalationHref({ requestId: "a", taskId: null })).toBe("/platform/approvals/a");
    expect(escalationHref({ requestId: null, taskId: "t" })).toBe("/platform/tasks/t");
  });
});
