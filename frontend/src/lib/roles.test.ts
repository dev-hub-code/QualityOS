import { describe, expect, it } from "vitest";
import {
  chosenPermissions,
  copyOf,
  mayEdit,
  offeredPermissions,
  permissionFields,
  permissionValues,
  readerIsSuper,
} from "./roles";
import type { ControlCenterRole } from "./types";

const role = (overrides: Partial<ControlCenterRole> = {}): ControlCenterRole => ({
  id: "r1",
  code: "SUPPORT_ENGINEER",
  name: "Support Engineer",
  description: null,
  superAdmin: false,
  active: true,
  version: 0,
  holders: 0,
  permissions: ["PLATFORM_SUPPORT_VIEW"],
  assignable: true,
  held: false,
  privileged: false,
  markedPrivileged: false,
  ...overrides,
});

describe("permissionFields", () => {
  it("offers one checkbox per permission, by area", () => {
    const fields = permissionFields([
      { code: "CC_ORG_VIEW", area: "Organisation", description: "Read departments", scopable: false, privileged: false },
      { code: "PLATFORM_AUDIT_VIEW", area: "Security", description: "Read the audit log", scopable: false, privileged: false },
      { code: "CC_ROLE_VIEW", area: "Access", description: "Read roles", scopable: false, privileged: false },
    ]);
    expect(fields.map(({ name }) => name)).toEqual([
      "permission:CC_ROLE_VIEW",
      "permission:CC_ORG_VIEW",
      "permission:PLATFORM_AUDIT_VIEW",
    ]);
    expect(fields.every(({ type }) => type === "checkbox")).toBe(true);
  });
});

describe("chosenPermissions", () => {
  it("separates the role's fields from the permissions ticked, and drops those unticked", () => {
    const values = { name: "Role", reason: "Needed", ...permissionValues(["B", "A"]), "permission:C": false };
    expect(chosenPermissions(values)).toEqual({ fields: { name: "Role", reason: "Needed" }, permissions: ["A", "B"] });
  });
});

describe("copyOf", () => {
  it("finds a name and code nobody has", () => {
    const original = role();
    expect(copyOf(original, [original])).toEqual({ code: "SUPPORT_ENGINEER_COPY", name: "Support Engineer (copy)" });
    const first = role({ id: "r2", code: "SUPPORT_ENGINEER_COPY", name: "Support Engineer (copy)" });
    expect(copyOf(original, [original, first])).toEqual({
      code: "SUPPORT_ENGINEER_COPY_2",
      name: "Support Engineer (copy 2)",
    });
  });
});

describe("mayEdit", () => {
  const held = ["PLATFORM_SUPPORT_VIEW", "CC_ROLE_MANAGE"];
  it("offers a role made only of what the reader holds", () => {
    expect(mayEdit(role(), held)).toBe(true);
  });
  it("never offers Super Admin, a role the reader holds, or one that allows more than the reader", () => {
    expect(mayEdit(role({ superAdmin: true }), held)).toBe(false);
    expect(mayEdit(role({ held: true }), held)).toBe(false);
    expect(mayEdit(role({ permissions: ["PLATFORM_BILLING_MANAGE"] }), held)).toBe(false);
  });
});

describe("the assignment ceiling", () => {
  const held = ["PLATFORM_SUPPORT_VIEW", "PLATFORM_BILLING_MANAGE", "CC_ROLE_MANAGE"];
  it("leaves a privileged role to a Super Admin", () => {
    const billing = role({ permissions: ["PLATFORM_BILLING_MANAGE"], privileged: true });
    expect(mayEdit(billing, held)).toBe(false);
    expect(mayEdit(billing, held, true)).toBe(true);
  });
  it("offers a permission that makes a role privileged only to a Super Admin, and says so", () => {
    const all = [
      { code: "PLATFORM_SUPPORT_VIEW", area: "Support", description: "Read tickets", scopable: false, privileged: false },
      { code: "PLATFORM_BILLING_MANAGE", area: "Billing", description: "Manage billing", scopable: false, privileged: true },
      { code: "CC_SECURITY_VIEW", area: "Security", description: "Read security", scopable: false, privileged: false },
    ];
    expect(offeredPermissions(all, held, false).map(({ code }) => code)).toEqual(["PLATFORM_SUPPORT_VIEW"]);
    expect(offeredPermissions(all, held, true).map(({ code }) => code)).toEqual([
      "PLATFORM_SUPPORT_VIEW",
      "PLATFORM_BILLING_MANAGE",
    ]);
    expect(permissionFields(all).find(({ name }) => name.endsWith("BILLING_MANAGE"))?.label).toBe(
      "Billing: Manage billing (makes the role privileged)",
    );
  });
  it("knows a Super Admin by the role they hold", () => {
    expect(readerIsSuper([role(), role({ superAdmin: true, held: true })])).toBe(true);
    expect(readerIsSuper([role({ superAdmin: true })])).toBe(false);
  });
});
