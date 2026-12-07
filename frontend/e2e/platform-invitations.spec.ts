import { expect, test } from "@playwright/test";
import { PASSWORD, signUp, unique } from "./helpers";
import { linkFromEmail } from "./mail";
import { makePlatformAdmin } from "./operators";

test("a Super Admin invites someone to Support, gives them a second role, and removes them", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const root = `root-${unique()}@example.com`;
  await signUp(page, root);
  makePlatformAdmin(root, true, false);
  await page.goto("/platform/operators");

  const email = `finance-${unique()}@example.com`;
  await page.getByRole("button", { name: "Invite", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Role").selectOption("SUPPORT_MANAGER");
  await dialog.getByLabel("Email").fill(email);
  await dialog.getByLabel("Reason").fill("Joining Support");
  await dialog.getByRole("button", { name: "Save" }).click();
  const row = page.getByRole("row").filter({ hasText: email });
  await expect(row).toContainText("Support Manager");
  // The buttons of a row are inside its card, not cut off by it.
  const button = (await row.getByRole("button", { name: "Withdraw" }).boundingBox())!;
  const main = (await page.getByRole("main").boundingBox())!;
  expect(button.x + button.width).toBeLessThanOrEqual(main.x + main.width);
  expect(await row.evaluate((r) => { const box = r.closest(".overflow-x-auto")!; return box.scrollWidth <= box.clientWidth; })).toBe(true);
  await page.screenshot({ path: test.info().outputPath("operators.png"), fullPage: true });

  const colleague = await (await browser.newContext()).newPage();
  await colleague.goto(await linkFromEmail(email, "/accept-invitation"));
  await expect(colleague.getByRole("heading", { name: "Join the ProductionOS team (Support Manager)" })).toBeVisible();
  await colleague.getByLabel("Your name").fill("Meera Shah");
  await colleague.getByLabel("Choose a password").fill(PASSWORD);
  await colleague.getByRole("button", { name: "Accept invitation" }).click();
  await expect(colleague).toHaveURL(/\/platform\/overview$/);
  await colleague.goto("/dashboard");
  await expect(colleague).toHaveURL(/\/platform\/overview$/);

  await page.reload();
  await page.getByLabel("Name or email").fill(email);
  await row.getByRole("button", { name: "Change roles" }).click();
  await expect(dialog.getByRole("checkbox", { name: "Support Manager" })).toBeChecked();
  await dialog.getByRole("checkbox", { name: "Senior Data Scientist" }).click();
  await dialog.getByLabel("Reason").fill("Promoted");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText("Senior Data Scientist, Support Manager");
  await colleague.goto("/platform/dashboard");
  await expect(colleague.getByRole("heading", { level: 1 })).toBeVisible();
  await expect(colleague.getByText("Your team does not have access")).toHaveCount(0);

  await row.getByRole("button", { name: "Deactivate" }).click();
  await dialog.getByLabel("Reason").fill("Left");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText(/deactivated/i);
  await colleague.context().clearCookies();
  await colleague.goto("/login");
  await colleague.getByLabel("Email").fill(email);
  await colleague.getByLabel("Password").fill(PASSWORD);
  await colleague.getByRole("button", { name: "Sign in" }).click();
  await expect(colleague.getByText("not active in any organisation")).toBeVisible();
});
