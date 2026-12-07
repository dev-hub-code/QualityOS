import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a default role is copied, changed and used, with no release", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `roles-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.goto("/platform");
  await expect(page).toHaveURL(/\/platform\/overview$/);
  for (const part of ["Customers", "Billing", "Support", "People", "Organisation", "Access", "Security"]) {
    await expect(page.getByRole("heading", { name: part, exact: true })).toBeVisible();
  }

  await page.getByRole("navigation", { name: "Control Center" }).getByRole("link", { name: "Roles" }).click();
  await expect(page).toHaveURL(/\/platform\/roles$/);
  const engineer = page.getByRole("row").filter({ hasText: "SUPPORT_ENGINEER" }).filter({ hasNotText: "SENIOR" });
  await expect(engineer).toContainText("Work on tickets");
  // Super Admin cannot be edited, nor copied.
  await expect(page.getByRole("row").filter({ hasText: "SUPER_ADMIN" }).getByRole("button")).toHaveCount(0);

  await engineer.getByRole("button", { name: "Copy" }).click();
  let dialog = page.getByRole("dialog");
  const code = `TRIAGE_${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_");
  await dialog.getByRole("textbox", { name: /^Code/ }).fill(code);
  await dialog.getByLabel("Name", { exact: true }).fill(`Triage ${id}`);
  await expect(dialog.getByRole("checkbox", { name: /Work on tickets/ })).toBeChecked();
  await dialog.getByRole("checkbox", { name: /Work on tickets/ }).uncheck();
  await dialog.getByLabel("Reason").fill("Reads tickets only");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  const triage = page.getByRole("row").filter({ hasText: code });
  await expect(triage).toContainText("Read tickets");
  await expect(triage).not.toContainText("Work on tickets");

  // Someone given it sees the pages it opens and no others.
  const context = await browser.newContext();
  const colleague = await context.newPage();
  const colleagueEmail = `triage-${id}@example.com`;
  await signUp(colleague, colleagueEmail);
  makePlatformAdmin(colleagueEmail, true, true, code);
  await colleague.goto("/platform");
  await expect(colleague).toHaveURL(/\/platform\/overview$/);
  await expect(colleague.getByRole("heading", { name: "Support", exact: true })).toBeVisible();
  await expect(colleague.getByRole("heading", { name: "Billing", exact: true })).toHaveCount(0);
  const menu = colleague.getByRole("navigation", { name: "Control Center" });
  await expect(menu.getByRole("link", { name: "Invoices" })).toHaveCount(0);

  // Changed in place, it applies on their next request.
  await triage.getByRole("button", { name: "Edit" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByRole("checkbox", { name: /Read invoices, payments and notices/ }).check();
  await dialog.getByLabel("Reason").fill("Also answers billing questions");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await colleague.reload();
  await expect(colleague.getByRole("heading", { name: "Billing", exact: true })).toBeVisible();
  await expect(menu.getByRole("link", { name: "Invoices" })).toBeVisible();
  await context.close();
});

test("a Super Admin marks a role privileged, so that only Super Admins give it", async ({ page }) => {
  const id = unique();
  const email = `ceiling-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  await page.goto("/platform/roles");

  // Access-control permissions make a role privileged on their own.
  const billing = page.getByRole("row").filter({ hasText: "BILLING_ADMIN" });
  await expect(billing).toContainText("Privileged: only a Super Admin gives it");
  await expect(billing.getByRole("button", { name: "Mark privileged" })).toBeVisible();

  const engineer = page.getByRole("row").filter({ hasText: "SUPPORT_ENGINEER" }).filter({ hasNotText: "SENIOR" });
  await engineer.getByRole("button", { name: "Copy" }).click();
  let dialog = page.getByRole("dialog");
  const code = `DESK_${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_");
  await dialog.getByRole("textbox", { name: /^Code/ }).fill(code);
  await dialog.getByLabel("Name", { exact: true }).fill(`Desk ${id}`);
  await dialog.getByLabel("Reason").fill("A desk role");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  const desk = page.getByRole("row").filter({ hasText: code });
  await expect(desk).not.toContainText("Privileged");

  await desk.getByRole("button", { name: "Mark privileged" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Reason").fill("Opens customer data");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(desk).toContainText("Privileged: only a Super Admin gives it");

  await desk.getByRole("button", { name: "Unmark privileged" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Reason").fill("Ordinary after all");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(desk).not.toContainText("Privileged");
});
