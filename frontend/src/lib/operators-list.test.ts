import { describe, expect, it } from "vitest";
import { operatorListPath, pageSummary } from "./operators-list";

describe("operatorListPath", () => {
  it("asks for one page, with only what was chosen", () => {
    expect(operatorListPath("", "", 0)).toBe(
      "/platform/operators?page=0&size=25",
    );
    expect(operatorListPath("  asha@example.com ", "ACTIVE", 2)).toBe(
      "/platform/operators?q=asha%40example.com&state=ACTIVE&page=2&size=25",
    );
  });
});

describe("pageSummary", () => {
  it("says which rows of how many", () => {
    expect(pageSummary(0, 25, 1309)).toBe("1–25 of 1,309");
    expect(pageSummary(52, 9, 1309)).toBe("1301–1309 of 1,309");
  });

  it("says when nothing matches", () => {
    expect(pageSummary(0, 0, 0)).toBe("None");
  });
});
