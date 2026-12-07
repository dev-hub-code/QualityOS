import { describe, expect, it } from "vitest";
import { gstReturnPath, returnMonth } from "./gst-return";

describe("returnMonth", () => {
  it("is the month before today's", () => {
    expect(returnMonth("2026-12-07")).toBe("2026-11");
    expect(returnMonth("2026-10-31")).toBe("2026-09");
  });

  it("goes back a year in January", () => {
    expect(returnMonth("2027-01-05")).toBe("2026-12");
  });

  it("names the month in the download's address", () => {
    expect(gstReturnPath("2026-11")).toBe("/api/v1/platform/invoices/gst-return?month=2026-11");
  });
});
