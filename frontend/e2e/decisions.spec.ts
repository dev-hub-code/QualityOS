import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("whoever asks cannot approve it; someone else does, from their own work", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const id = unique();
  const askerEmail = `ask-${id}@example.com`;
  const approverEmail = `approve-${id}@example.com`;
  const approver = await (await browser.newContext()).newPage();
  // A Super Admin holds every permission, approving included, and still cannot approve their own request.
  await signUp(page, askerEmail);
  makePlatformAdmin(askerEmail);
  await signUp(approver, approverEmail);
  makePlatformAdmin(approverEmail, true, true, "SUPPORT_MANAGER");

  await page.goto("/platform/approvals");
  await page.getByRole("button", { name: "Ask for approval" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("What needs approving").fill(`New laptop ${id}`);
  await dialog.getByLabel("Details").fill("The old one no longer charges.");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(page).toHaveURL(/\/platform\/approvals\/[0-9a-f-]{36}$/);
  await expect(page.getByRole("heading", { name: `New laptop ${id}` })).toBeVisible();
  await expect(page.getByText("You asked for this, so someone else decides it.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Approve" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Withdraw" })).toBeVisible();

  // The approver finds it waiting in their own work.
  await approver.goto("/platform/workspace");
  await approver.getByRole("link", { name: `New laptop ${id}` }).click();
  await approver.getByRole("button", { name: "Reject" }).click();
  await approver.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(approver.getByRole("dialog")).toBeVisible();
  await approver.keyboard.press("Escape");
  await expect(approver.getByRole("dialog")).toHaveCount(0);
  await approver.getByRole("button", { name: "Approve" }).click();
  await approver.getByRole("dialog").getByLabel("Note (optional)").fill("Go ahead");
  await approver.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(approver.getByRole("dialog")).toHaveCount(0);
  await expect(approver.getByRole("list", { name: "Decisions" })).toContainText("Approved: Asha Rao");
  await expect(approver.getByRole("button", { name: "Approve" })).toHaveCount(0);

  await page.reload();
  await expect(page.getByText("Approved", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("list", { name: "Decisions" })).toContainText("Go ahead");
  await expect(page.getByRole("button", { name: "Withdraw" })).toHaveCount(0);
});

test("rules say who decides and when things are escalated", async ({ page }) => {
  test.setTimeout(90_000);
  const id = unique();
  const email = `rules-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  await page.goto("/platform/decision-rules");
  await page.getByRole("button", { name: "New approval rule" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Code", { exact: true }).fill(`AR${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_"));
  await dialog.getByLabel("Name", { exact: true }).fill(`Spend ${id}`);
  await dialog.getByLabel("Approvals needed, from different people").fill("2");
  await dialog.getByLabel("Reason").fill("Larger purchases");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  const row = page.getByRole("row").filter({ hasText: `Spend ${id}` });
  await expect(row).toContainText("CC_APPROVE");
  await expect(row).toContainText("May not approve");
  await expect(page.getByRole("row").filter({ hasText: "Late tasks" }).first()).toContainText("1 day");
});
