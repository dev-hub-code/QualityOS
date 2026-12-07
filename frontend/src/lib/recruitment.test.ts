import { describe, expect, it } from "vitest";
import { budget, MOVE_OPTIONS, pipeline, rupees } from "./recruitment";

describe("recruitment", () => {
  it("writes pay in Indian grouping", () => {
    expect(rupees(1500000)).toBe("₹15,00,000");
    expect(budget(600000, 1500000)).toBe("₹6,00,000 to ₹15,00,000");
    expect(budget(null, 900000)).toBe("up to ₹9,00,000");
  });

  it("never offers an offer or a hire as a stage to set by hand", () => {
    expect(MOVE_OPTIONS.map(({ value }) => value)).not.toContain("OFFER");
    expect(MOVE_OPTIONS.map(({ value }) => value)).not.toContain("HIRED");
  });

  it("counts candidates at each stage in pipeline order", () => {
    expect(pipeline(["INTERVIEW", "APPLIED", "INTERVIEW", "REJECTED"])).toEqual([
      ["APPLIED", 1],
      ["SCREENING", 0],
      ["INTERVIEW", 2],
      ["OFFER", 0],
      ["HIRED", 0],
    ]);
  });
});
