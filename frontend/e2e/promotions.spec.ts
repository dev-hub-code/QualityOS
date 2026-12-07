import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("sales writes a code, billing makes it live, and a customer's first invoice takes it off", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const code = `E2E-${id.replace(/[^0-9]/g, "").slice(-10)}`;
  const salesEmail = `promo-sales-${id}@example.com`;
  await signUp(page, salesEmail);
  makePlatformAdmin(salesEmail, true, true, "SALES_MANAGER");

  await page.goto("/platform/promotions");
  await page.getByRole("button", { name: "Write a code" }).click();
  const write = page.getByRole("dialog");
  await write.getByLabel("Code").fill(code);
  await write.getByLabel("What it is for").fill("Spring offer for new customers");
  await write.getByLabel("Percentage off (up to 50)").fill("20");
  await write.getByLabel("Only for Starter").check();
  await write.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: code, level: 1 })).toBeVisible();
  const promotionUrl = page.url();
  await page.getByRole("button", { name: "Ask to go live" }).click();
  await expect(page.getByText("Waiting to go live").first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Make live" })).toHaveCount(0);

  const billing = await (await browser.newContext()).newPage();
  const billingEmail = `promo-billing-${id}@example.com`;
  await signUp(billing, billingEmail);
  makePlatformAdmin(billingEmail, true, true, "BILLING_ADMIN");
  await billing.goto(promotionUrl);
  await billing.getByRole("button", { name: "Make live" }).click();
  await expect(billing.getByText("Live", { exact: true }).first()).toBeVisible();

  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `promo-customer-${id}@example.com`);
  await customer.goto("/settings/billing");
  await customer.getByLabel("Promotion code").fill("nope-" + id.slice(-6));
  await customer.getByRole("button", { name: "Apply" }).click();
  await expect(customer.getByRole("alert").filter({ hasText: "We do not know that code" })).toBeVisible();
  await customer.getByLabel("Promotion code").fill(code.toLowerCase());
  await customer.getByRole("button", { name: "Apply" }).click();
  await expect(customer.getByRole("status").filter({ hasText: `${code}: 20% off` })).toBeVisible();
  await expect(customer.getByText(`₹2,399.20 on the first invoice with ${code}`)).toBeVisible();

  await customer.getByRole("button", { name: "Choose Starter" }).click();
  await customer.getByRole("alertdialog").getByRole("button", { name: "Choose Starter" }).click();
  await expect(customer.getByText(`less ₹599.80 with ${code}`).first()).toBeVisible();

  await billing.reload();
  await expect(billing.getByRole("table", { name: "Invoices it was used on" })).toContainText("Not paid yet");
  await expect(billing.getByText("1 used")).toBeVisible();
});
