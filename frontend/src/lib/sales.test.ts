import { describe, expect, it } from "vitest";
import { approvalsNeeded, netPrice, nextSteps, rupees } from "@/lib/sales";

const limits = [
  { ruleId: "b", ruleCode: "DISCOUNT_FINANCE", ruleName: "Discount: finance", approverPermission: "PLATFORM_BILLING_MANAGE", abovePercent: 25, version: 0 },
  { ruleId: "a", ruleCode: "DISCOUNT_SALES", ruleName: "Discount: sales", approverPermission: "CC_DISCOUNT_APPROVE", abovePercent: 10, version: 0 },
];

describe("sales", () => {
  it("names every approval a discount is above, lowest limit first", () => {
    expect(approvalsNeeded(10, limits)).toEqual([]);
    expect(approvalsNeeded(10.5, limits)).toEqual(["Discount: sales"]);
    expect(approvalsNeeded(25, limits)).toEqual(["Discount: sales"]);
    expect(approvalsNeeded(30, limits)).toEqual(["Discount: sales", "Discount: finance"]);
  });

  it("works out the price as the database does", () => {
    expect(netPrice(5999, 30)).toBe(4199.3);
    expect(netPrice(5999, 0)).toBe(5999);
    expect(netPrice(100, 100)).toBe(0);
  });

  it("offers only the next steps a proposal can take", () => {
    expect(nextSteps("DRAFT").map((step) => step.label)).toEqual(["Submit", "Change", "Withdraw"]);
    expect(nextSteps("PENDING_APPROVAL").map((step) => step.label)).toEqual(["Withdraw"]);
    expect(nextSteps("SENT").map((step) => step.status)).toEqual(["ACCEPTED", "DECLINED", "WITHDRAWN"]);
    expect(nextSteps("ACCEPTED")).toEqual([]);
  });

  it("writes rupees the Indian way", () => {
    expect(rupees(120000)).toBe("₹1,20,000.00");
  });
});
