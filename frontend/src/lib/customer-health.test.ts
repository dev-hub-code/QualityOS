import { describe, expect, it } from "vitest";
import { healthListPath, sinceText } from "./customer-health";

describe("healthListPath", () => {
  it("asks for one page with only what was chosen", () => {
    expect(healthListPath("", "", "", 0)).toBe("/platform/customer-health?page=0&size=25");
    expect(healthListPath("AT_RISK", " Acme ", "MINE", 1)).toBe(
      "/platform/customer-health?level=AT_RISK&q=Acme&followUp=MINE&page=1&size=25",
    );
  });
});

describe("sinceText", () => {
  it("names the level and the day it began, in India's time", () => {
    expect(sinceText("AT_RISK", "2026-12-02T20:00:00Z")).toBe("At risk since 3 Dec");
  });
});
