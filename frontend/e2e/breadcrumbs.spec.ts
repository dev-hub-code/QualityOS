import { expect, test } from "@playwright/test";
import { apiCaller, signUp } from "./helpers";

test("breadcrumbs lead from a record back through its list to the dashboard", async ({ page }) => {
  await signUp(page);
  const trail = page.getByRole("navigation", { name: "Breadcrumb" });
  await expect(page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: "Dashboard" })).toBeVisible();
  await expect(trail).toHaveCount(0);

  const supplier = await apiCaller(page)("POST", "/suppliers", { code: "SUP", name: "Bharat Steels" });
  await page.goto(`/suppliers/${supplier.id}`);
  await expect(trail.getByRole("listitem")).toHaveText(["Home", "Set up", "Suppliers", /Bharat Steels/]);
  await expect(trail.locator("[aria-current=page]")).toHaveText(/Bharat Steels/);

  await trail.getByRole("link", { name: "Suppliers" }).click();
  await expect(page).toHaveURL(/\/suppliers$/);
  await expect(trail.getByRole("listitem")).toHaveText(["Home", "Set up", "Suppliers"]);
  await trail.getByRole("link", { name: "Home" }).click();
  await expect(page).toHaveURL(/\/dashboard$/);
});

test("breadcrumbs fit a phone, and the menu closes after a choice", async ({ page }) => {
  await signUp(page);
  await page.setViewportSize({ width: 360, height: 740 });
  const supplier = await apiCaller(page)("POST", "/suppliers", { code: "SUP", name: "A supplier with a very long name ".repeat(4) });
  await page.goto(`/suppliers/${supplier.id}`);
  const trail = page.getByRole("navigation", { name: "Breadcrumb" });
  await expect(trail.getByRole("listitem")).toHaveCount(4);
  const box = await trail.boundingBox();
  expect(box!.x + box!.width).toBeLessThanOrEqual(360);
  for (const item of await trail.getByRole("listitem").all()) {
    const at = await item.boundingBox();
    expect(at!.x + at!.width).toBeLessThanOrEqual(360);
  }
  await page.getByRole("button", { name: "Open menu" }).click();
  await page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: "Suppliers" }).click();
  await expect(page.getByRole("button", { name: "Open menu" })).toBeVisible();
});
