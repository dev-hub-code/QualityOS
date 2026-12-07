import { describe, expect, it } from "vitest";
import { indiaToday, leaveSpan, shiftMonth, worked } from "@/lib/hr";

describe("hr", () => {
  it("moves between months across years", () => {
    expect(shiftMonth("2026-12-01", 1)).toBe("2027-01-01");
    expect(shiftMonth("2027-01-15", -1)).toBe("2026-12-01");
    expect(shiftMonth("2026-03-01", 0)).toBe("2026-03-01");
  });

  it("writes hours worked", () => {
    expect(worked(510)).toBe("8 h 30 m");
    expect(worked(65)).toBe("1 h 05 m");
    expect(worked(null)).toBe("");
  });

  it("takes today from India's clock", () => {
    expect(indiaToday(new Date("2026-12-02T20:00:00Z"))).toBe("2026-12-03");
  });

  it("says how long leave is", () => {
    expect(leaveSpan("2027-03-08", "2027-03-09", 2)).toBe("2 days, 8 Mar to 9 Mar");
    expect(leaveSpan("2027-03-08", "2027-03-08", 0.5)).toBe("half a day, 8 Mar");
  });
});
