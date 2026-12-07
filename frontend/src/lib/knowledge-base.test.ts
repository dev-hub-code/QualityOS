import { describe, expect, it } from "vitest";
import { articleReply, helpPath, reviewOverdue } from "./knowledge-base";

describe("knowledge base", () => {
  it("points a customer at an article in the app", () => {
    expect(helpPath("a-1")).toBe("/support/help/a-1");
    expect(articleReply("Reset a password", "https://app.example.com/support/help/a-1")).toContain(
      "Reset a password\nhttps://app.example.com/support/help/a-1",
    );
  });

  it("is due for review on its day and after", () => {
    expect(reviewOverdue("2026-12-03", "2026-12-03")).toBe(true);
    expect(reviewOverdue("2026-12-02", "2026-12-03")).toBe(true);
    expect(reviewOverdue("2026-12-04", "2026-12-03")).toBe(false);
    expect(reviewOverdue(null, "2026-12-03")).toBe(false);
  });
});
