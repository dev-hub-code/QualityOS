import { describe, expect, it } from "vitest";
import { percentOff, promotionTerms, usesLabel } from "./promotions";

describe("promotions", () => {
  it("says what a code is for", () => {
    expect(promotionTerms({ planNames: null, cycles: null, endsOn: null })).toBe("On the first invoice for any plan");
    expect(promotionTerms({ planNames: ["Starter"], cycles: ["ANNUAL"], endsOn: null })).toBe(
      "On the first invoice for the Starter plan, annual billing",
    );
    expect(promotionTerms({ planNames: ["Starter", "Growth"], cycles: ["MONTHLY", "ANNUAL"], endsOn: null })).toBe(
      "On the first invoice for the Starter, Growth plans",
    );
  });

  it("counts uses against the limit", () => {
    expect(usesLabel(3, null)).toBe("3 used");
    expect(usesLabel(3, 10)).toBe("3 of 10 used");
    expect(percentOff(20.0)).toBe("20% off");
    expect(percentOff(12.5)).toBe("12.5% off");
  });
});
