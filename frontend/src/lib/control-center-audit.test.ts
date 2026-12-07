import { describe, expect, it } from "vitest";
import {
  auditQuery,
  describeFilters,
  NO_FILTERS,
  setFilters,
} from "./control-center-audit";

describe("searching the Control Center audit log", () => {
  it("sends only the filters that are set, trimmed", () => {
    expect(setFilters({ ...NO_FILTERS, actor: "  asha ", action: "" })).toEqual(
      { actor: "asha" },
    );
    expect(
      auditQuery(
        { ...NO_FILTERS, action: "PRIVILEGED_ROLE", from: "2026-12-01" },
        2,
        25,
      ),
    ).toBe("action=PRIVILEGED_ROLE&from=2026-12-01&page=2&size=25");
  });

  it("describes what an export was narrowed by", () => {
    expect(describeFilters({})).toBe("everything");
    expect(
      describeFilters(
        { action: "WORK_HANDED_OVER", departmentId: "d1", to: "2026-12-04" },
        () => "Sales",
      ),
    ).toBe("action WORK_HANDED_OVER, department Sales, to 2026-12-04");
  });
});
