import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("an engineer takes a customer's request, triages it and answers it in time", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer);
  const subject = `Labels print blank ${id}`;
  await customer.goto("/support");
  await customer.getByRole("button", { name: "New request" }).click();
  await customer.getByRole("dialog").getByLabel("Subject").fill(subject);
  await customer.getByRole("dialog").getByLabel("How can we help?").fill("Nothing comes out of the printer.");
  await customer.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(customer.getByRole("heading", { name: subject })).toBeVisible();

  const email = `engineer-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SUPPORT_ENGINEER");
  await page.goto("/platform/support");
  await page.getByRole("tab", { name: "Nobody has" }).click();
  await page.getByLabel("Number or words").fill(subject);
  const row = page.getByRole("row", { name: new RegExp(subject) });
  await expect(row).toContainText("not triaged");
  await expect(row).toContainText("First response: Due");
  await row.getByRole("link", { name: new RegExp(subject) }).click();
  await expect(page.getByRole("heading", { name: subject })).toBeVisible();

  await page.getByRole("button", { name: "Take it" }).click();
  await expect(page.getByRole("button", { name: "Give it up" })).toBeVisible();

  await page.getByRole("button", { name: "Triage", exact: true }).click();
  const triage = page.getByRole("dialog");
  await triage.getByLabel("Category").selectOption({ label: "Something is broken" });
  await triage.getByLabel("Priority").selectOption({ label: "Urgent" });
  await triage.getByLabel("Severity").selectOption({ label: "Blocker: they cannot work" });
  await triage.getByRole("button", { name: "Save" }).click();
  await expect(triage).toHaveCount(0);
  await expect(page.getByText("Blocker: they cannot work")).toBeVisible();

  await page.getByRole("button", { name: "Reply to customer" }).click();
  await page.getByRole("dialog", { name: "Reply to the customer" }).getByRole("textbox").fill("Please reinstall the driver.");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText(/^Met, due/)).toBeVisible();
  await expect(page.getByText(/Triaged: Urgent priority, blocker/)).toBeVisible();

  await page.goto("/platform/support");
  await expect(page.getByRole("row", { name: new RegExp(subject) })).toContainText("Urgent");

  await customer.reload();
  await expect(customer.getByText("Please reinstall the driver.")).toBeVisible();
  await expect(customer.getByText("Urgent")).toHaveCount(0);
});

test("the Support Manager keeps the desk's holidays; an engineer only reads them", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const id = unique();
  const managerEmail = `support-manager-${id}@example.com`;
  await signUp(page, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "SUPPORT_MANAGER");
  await page.goto("/platform/support-settings");
  await expect(page.getByRole("row", { name: /Urgent/ })).toContainText("1 h");

  const day = `20${40 + (Number(id.replace(/\D/g, "").slice(-2)) % 50)}-03-14`;
  await page.getByRole("button", { name: "Add holiday" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Day").fill(day);
  await dialog.getByLabel("Name").fill(`Holi ${id}`);
  await dialog.getByLabel("Reason").fill("Office closed");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByRole("list", { name: "Holidays" })).toContainText(`Holi ${id}`);

  const engineer = await (await browser.newContext()).newPage();
  const engineerEmail = `support-engineer-${id}@example.com`;
  await signUp(engineer, engineerEmail);
  makePlatformAdmin(engineerEmail, true, true, "SUPPORT_ENGINEER");
  await engineer.goto("/platform/support-settings");
  await expect(engineer.getByText("Your team does not have access")).toBeVisible();

  await page.getByRole("button", { name: `Remove Holi ${id} on ${day}` }).click();
  await page.getByRole("dialog").getByLabel("Reason").fill("Moved");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("list", { name: "Holidays" })).not.toContainText(`Holi ${id}`);
});
