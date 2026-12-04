import { describe, expect, it } from "vitest";
import { groupWork } from "./handover";
import type { OpenWork } from "./types";

const item = (kind: OpenWork["kind"], id: string): OpenWork => ({
  kind,
  id,
  number: id,
  title: id,
  link: `/x/${id}`,
  since: "2026-12-01T00:00:00Z",
});

describe("handing over open work", () => {
  it("groups work by kind, in a fixed order, leaving out kinds with nothing", () => {
    const groups = groupWork([item("DEAL", "d1"), item("TASK", "t1"), item("DEAL", "d2")]);
    expect(groups.map(({ kind }) => kind)).toEqual(["TASK", "DEAL"]);
    expect(groups[1].items.map(({ id }) => id)).toEqual(["d1", "d2"]);
    expect(groups[1].label).toBe("Deals");
  });

  it("has nothing to group when nothing is open", () => {
    expect(groupWork([])).toEqual([]);
  });
});
