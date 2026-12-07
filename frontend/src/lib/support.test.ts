import { describe, expect, it } from "vitest";
import { clockState, describeTicketActivity, nextClock, workingTime } from "@/lib/support";

const NOW = new Date("2026-12-03T06:00:00Z");
const sla = {
  firstResponseDue: "2026-12-03T10:00:00Z",
  firstRespondedAt: null,
  firstResponseBreached: false,
  resolutionDue: "2026-12-08T10:00:00Z",
  resolvedAt: null,
  resolutionBreached: false,
  paused: false,
};

describe("support", () => {
  it("says working time in days of nine hours", () => {
    expect(workingTime(60)).toBe("1 h");
    expect(workingTime(540)).toBe("1 day");
    expect(workingTime(2700)).toBe("5 days");
    expect(workingTime(600)).toBe("1 day 1 h");
    expect(workingTime(45)).toBe("45 min");
  });

  it("follows the first response until it is given, then the resolution", () => {
    expect(nextClock(sla, NOW)).toMatchObject({ name: "First response", tone: "fine" });
    expect(nextClock({ ...sla, firstRespondedAt: "2026-12-03T07:00:00Z" }, NOW)).toMatchObject({ name: "Resolution", tone: "fine" });
    expect(nextClock({ ...sla, firstResponseDue: null }, NOW).name).toBe("Resolution");
    expect(nextClock({ ...sla, firstResponseBreached: true }, NOW).tone).toBe("late");
  });

  it("warns within the hour, stops while waiting and shows whether it was met", () => {
    expect(clockState("2026-12-03T06:30:00Z", null, false, false, NOW).tone).toBe("soon");
    expect(clockState("2026-12-03T06:30:00Z", null, false, true, NOW).tone).toBe("paused");
    expect(clockState("2026-12-03T06:30:00Z", "2026-12-03T06:10:00Z", false, false, NOW).tone).toBe("done");
    expect(clockState("2026-12-03T05:30:00Z", "2026-12-03T06:10:00Z", true, false, NOW).text).toMatch(/^Met late/);
    expect(clockState(null, null, false, false, NOW).tone).toBe("none");
  });

  it("describes a ticket's history", () => {
    expect(describeTicketActivity("ASSIGNED", { to: "Meera", from: null })).toBe("Given to Meera");
    expect(describeTicketActivity("ASSIGNED", { to: "Meera", from: "Ravi" })).toBe("Given to Meera, from Ravi");
    expect(describeTicketActivity("UNASSIGNED", { from: "Meera", to: null })).toBe("Taken from Meera");
    expect(describeTicketActivity("TRIAGED", { after: { priority: "URGENT", severity: "BLOCKER" } })).toBe(
      "Triaged: Urgent priority, blocker",
    );
    expect(describeTicketActivity("RESOLUTION_BREACHED", {})).toBe("Missed its resolution time");
  });
});
