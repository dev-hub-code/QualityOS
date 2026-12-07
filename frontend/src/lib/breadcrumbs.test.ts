import { readdirSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";
import { breadcrumbs } from "./breadcrumbs";
import { CONTROL_CENTER_NAV, NAV_ITEMS } from "./navigation";

const ID = "01a2308f-db25-7d62-9cd1-de43a994e01f";
const trail = (path: string, titles: Record<string, string> = {}, openable = NAV_ITEMS, home: string | undefined = "/dashboard") =>
  breadcrumbs(path, openable, (at) => titles[at], home);
const platform = CONTROL_CENTER_NAV.flatMap((section) => section.items);

describe("breadcrumbs", () => {
  it("follows the menu to a list, whose own crumb is not a link", () => {
    expect(trail("/suppliers")).toEqual([{ label: "Home", href: "/dashboard" }, { label: "Set up" }, { label: "Suppliers" }]);
  });

  it("names a record by its heading and links the list", () => {
    expect(trail(`/suppliers/${ID}`, { [`/suppliers/${ID}`]: "Acme" }).slice(2)).toEqual([
      { label: "Suppliers", href: "/suppliers" },
      { label: "Acme" },
    ]);
  });

  it("never shows a bare id while the record loads", () => {
    expect(trail(`/suppliers/${ID}`).at(-1)).toEqual({ label: "Details" });
  });

  it("links the record from a page beneath it", () => {
    const order = `/purchase-orders/${ID}`;
    expect(trail(`${order}/edit`, { [order]: "PO-1", [`${order}/edit`]: "Edit PO-1" }).slice(-2)).toEqual([
      { label: "PO-1", href: order },
      { label: "Edit" },
    ]);
  });

  it("reads a batch or serial number out of the address", () => {
    expect(trail("/traceability/PB%2F1/recall").slice(-2)).toEqual([
      { label: "PB/1", href: "/traceability/PB%2F1" },
      { label: "Recall" },
    ]);
    expect(trail("/traceability/serials/SN%20%251").at(-1)).toEqual({ label: "SN %1" });
    expect(trail("/traceability/%E0%A4").at(-1)).toEqual({ label: "%E0%A4" });
  });

  it("says a name shared by a group and its item once", () => {
    expect(trail("/traceability").map(({ label }) => label)).toEqual(["Home", "Traceability"]);
  });

  it("names a page the user may not open without linking it", () => {
    expect(trail(`/suppliers/${ID}`, {}, [])[2]).toEqual({ label: "Suppliers", href: undefined });
  });

  it("keeps the Control Center apart from the workspace", () => {
    expect(trail(`/platform/plans/${ID}`, { [`/platform/plans/${ID}`]: "Growth" }, platform, "/platform/dashboard")).toEqual([
      { label: "Control Center", href: "/platform/dashboard" },
      { label: "Billing" },
      { label: "Plans", href: "/platform/plans" },
      { label: "Growth" },
    ]);
  });

  it("has no home where the user has none, and none on the first page itself", () => {
    expect(breadcrumbs("/settings", NAV_ITEMS, () => undefined, undefined).map(({ label }) => label)).toEqual(["Account and help", "My account"]);
    expect(trail("/dashboard")).toEqual([]);
    expect(trail("/platform/dashboard", {}, platform, "/platform/dashboard")).toEqual([]);
  });

  it("covers every page of the app", () => {
    const root = join(process.cwd(), "src/app/(app)");
    const pages = readdirSync(root, { recursive: true, encoding: "utf8" })
      .filter((file) => file.endsWith("page.tsx"))
      .map((file) => `/${relative(root, join(root, file)).replace(/\/?page\.tsx$/, "")}`.replace(/\[\w+\]/g, ID));
    expect(pages.length).toBeGreaterThan(80);
    const bare = pages.filter((page) => trail(page, {}, platform.concat(NAV_ITEMS), page.startsWith("/platform") ? "/platform/dashboard" : "/dashboard").length === 0);
    expect(bare.sort()).toEqual(["/dashboard", "/platform", "/platform/dashboard"]);
  });
});
