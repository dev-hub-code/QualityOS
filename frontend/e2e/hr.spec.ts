import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function reportsTo(personEmail: string, managerEmail: string) {
  const sql = `UPDATE control_center.employees SET manager_id = (SELECT e.id FROM control_center.employees e JOIN users u ON u.id = e.user_id WHERE u.email = '${managerEmail}') WHERE user_id = (SELECT id FROM users WHERE email = '${personEmail}')`;
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c", sql]);
}

/** A weekday from 2040 on that is not yet a holiday, so a run never collides with one an earlier run kept. */
function freeHoliday(): string {
  const sql = `SELECT d::date FROM generate_series('2040-01-01'::date, '2099-12-31'::date, interval '1 day') d
    WHERE extract(isodow FROM d) < 6
      AND NOT EXISTS (SELECT 1 FROM control_center.hr_holidays h WHERE h.holiday_on = d::date)
    ORDER BY random() LIMIT 1`;
  return execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-tAc", sql])
    .toString()
    .trim();
}

test("an engineer asks for leave, their manager approves it, and the engineer checks in", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `engineer-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SUPPORT_ENGINEER");
  const manager = await (await browser.newContext()).newPage();
  const managerEmail = `manager-${id}@example.com`;
  await signUp(manager, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "SUPPORT_MANAGER");
  reportsTo(email, managerEmail);

  await page.goto("/platform/leave");
  await page.getByRole("button", { name: "2027", exact: true }).click();
  await expect(page.getByRole("table", { name: "Leave balances" })).toContainText("Casual leave");
  await page.getByRole("button", { name: "Ask for leave" }).click();
  const ask = page.getByRole("dialog");
  await ask.getByLabel("Leave").selectOption({ label: "Casual leave" });
  await ask.getByLabel("From").fill("2027-03-08");
  await ask.getByLabel("To").fill("2027-03-09");
  await ask.getByLabel("Reason").fill("Family wedding");
  await ask.getByRole("button", { name: "Save" }).click();
  await expect(ask).toHaveCount(0);
  await expect(page.getByText("Casual leave, 2 days, 8 Mar to 9 Mar")).toBeVisible();
  await expect(page.getByText(/waiting for/)).toBeVisible();

  await manager.goto("/platform/leave");
  await manager.getByRole("tab", { name: /To decide/ }).click();
  await manager.getByRole("button", { name: /^Approve LV-/ }).click();
  await expect(manager.getByText("No leave requests.")).toBeVisible();
  await manager.getByRole("tab", { name: "My team" }).click();
  await expect(manager.getByText("Approved", { exact: true })).toBeVisible();

  await page.reload();
  await expect(page.getByText("Approved", { exact: true }).first()).toBeVisible();

  await page.goto("/platform/attendance");
  await page.getByRole("button", { name: "Check in" }).click();
  await expect(page.getByText(/Checked in at/)).toBeVisible();
  await page.getByRole("button", { name: "Check out" }).click();
  await expect(page.getByText(/Checked out at/)).toBeVisible();
  await expect(page.getByRole("table", { name: "Attendance" })).toContainText("Present");

  // Their own file, which HR keeps.
  await page.goto("/platform/my-file");
  await expect(page.getByText("Seen only by HR and by the person it is about.")).toBeVisible();
});

test("HR keeps leave types and holidays; an engineer only reads them", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const id = unique();
  const email = `senior-hr-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SENIOR_HR");
  await page.goto("/platform/hr-settings");
  await expect(page.getByRole("row", { name: /Casual leave/ })).toContainText("12");

  // A weekday far ahead that no earlier run took: two holidays cannot share a day.
  const day = freeHoliday();
  await page.getByRole("button", { name: "Add holiday" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Day").fill(day);
  await dialog.getByLabel("Name").fill(`Holi ${id}`);
  await dialog.getByLabel("Reason").fill("Office closed");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);

  const engineer = await (await browser.newContext()).newPage();
  const engineerEmail = `engineer-hr-${id}@example.com`;
  await signUp(engineer, engineerEmail);
  makePlatformAdmin(engineerEmail, true, true, "SUPPORT_ENGINEER");
  await engineer.goto("/platform/hr-settings");
  await expect(engineer.getByText("Your team does not have access")).toBeVisible();
});
