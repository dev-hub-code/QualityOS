import { describe, expect, it } from "vitest";
import { scoreBadge, scoreText } from "./ticket-rating";

describe("ticket rating", () => {
  it("names the score in words", () => {
    expect(scoreText(4)).toBe("4 of 5, Good");
    expect(scoreText(1)).toBe("1 of 5, Very poor");
  });

  it("counts only 4 and 5 as satisfied", () => {
    expect([1, 2, 3, 4, 5].map(scoreBadge)).toEqual(["CRITICAL", "CRITICAL", "WATCH", "PASS", "PASS"]);
  });
});
