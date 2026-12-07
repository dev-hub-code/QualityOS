import { describe, expect, it } from "vitest";
import { daysUntil, dueLabel, progress, signInSummary, VULNERABILITY_STATUS_OPTIONS } from "./security";

describe("security", () => {
  it("counts whole calendar days to a deadline", () => {
    expect(daysUntil("2026-12-10", "2026-12-03")).toBe(7);
    expect(daysUntil("2026-12-03", "2026-12-03")).toBe(0);
    expect(daysUntil("2026-11-30", "2026-12-03")).toBe(-3);
  });

  it("says how a deadline stands", () => {
    expect(dueLabel("2026-12-04", "2026-12-03")).toBe("Due in 1 day");
    expect(dueLabel("2026-12-03", "2026-12-03")).toBe("Due today");
    expect(dueLabel("2026-12-01", "2026-12-03")).toBe("2 days late");
  });

  it("never offers accepting a risk by hand", () => {
    expect(VULNERABILITY_STATUS_OPTIONS.map(({ value }) => value)).not.toContain("ACCEPTED");
  });

  it("rounds review progress down, and an empty review is done", () => {
    expect(progress(2, 3)).toBe(66);
    expect(progress(0, 0)).toBe(100);
  });

  it("says how a sign-in went", () => {
    expect(signInSummary("SUCCESS", true, false)).toBe("Signed in with authenticator");
    expect(signInSummary("SUCCESS", false, false)).toBe("Signed in");
    expect(signInSummary("WRONG_PASSWORD", false, true)).toBe("Wrong password, account locked");
    expect(signInSummary("UNKNOWN_ACCOUNT", false, false)).toBe("No such account");
  });
});
