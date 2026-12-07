import { describe, expect, it } from "vitest";
import { closureText, daysUntilErased } from "./organisation-closure";

const closure = {
  closedAt: "2026-12-01T10:00:00Z",
  reason: "Contract ended",
  eraseAfter: "2027-03-01T10:00:00Z",
  erasedAt: null,
};

describe("organisation closure", () => {
  it("counts the days left before erasure", () => {
    expect(daysUntilErased(closure, new Date("2027-02-27T10:00:00Z"))).toBe(2);
    expect(daysUntilErased(closure, new Date("2027-03-02T10:00:00Z"))).toBe(0);
  });

  it("says what closing means now", () => {
    expect(closureText(closure, new Date("2027-02-28T10:00:00Z"))).toContain(
      "erased in 1 day",
    );
    expect(closureText(closure, new Date("2027-01-30T10:00:00Z"))).toContain(
      "erased in 30 days",
    );
    expect(closureText(closure, new Date("2027-03-05T10:00:00Z"))).toContain(
      "next run of the erasure job",
    );
    expect(closureText({ ...closure, erasedAt: "2027-03-01T16:00:00Z" })).toBe(
      "Its data has been erased. Only its billing records are kept.",
    );
  });
});
