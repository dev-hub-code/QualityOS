import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a locked account raises an alert, and security signs it out and makes an incident of it", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const id = unique();
  const customerEmail = `locked-${id}@example.com`;
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, customerEmail);

  // Someone guessing the customer's password, through the app's own sign-in, until the account locks.
  const origin = new URL(customer.url()).origin;
  for (let attempt = 0; attempt < 10; attempt++) {
    const response = await page.request.post("/api/auth/login", {
      data: { email: customerEmail, password: "not-the-password" },
      headers: { origin },
    });
    expect(response.status()).toBe(401);
  }

  const managerEmail = `sec-manager-${id}@example.com`;
  await signUp(page, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "SECURITY_MANAGER");

  await page.goto("/platform/security/sign-ins");
  await page.getByRole("link", { name: new RegExp(`Account ${customerEmail} was locked`) }).click();
  await expect(page.getByText("Customer account", { exact: true })).toBeVisible();
  await expect(page.getByRole("table", { name: "Recent sign-ins" })).toContainText("Wrong password, account locked");

  await page.getByRole("button", { name: "Sign out everywhere" }).click();
  await page.getByRole("dialog").getByLabel(/Reason/).fill("Someone is guessing their password");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Signed out everywhere", { exact: true })).toBeVisible();

  // The customer's session ends at once: their next request is refused and they are sent to sign in.
  await customer.reload();
  await expect(customer).toHaveURL(/\/login/);

  await page.getByRole("button", { name: "Make an incident" }).click();
  await page.getByRole("dialog").getByLabel("Severity").selectOption({ label: "Sev 2: major" });
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: new RegExp(`Account ${customerEmail} was locked`) })).toBeVisible();
  await expect(page).toHaveURL(/\/platform\/security\/incidents\//);

  await page.goto("/platform/security/sign-ins");
  await page.getByRole("tab", { name: "Sign-ins" }).click();
  await page.getByLabel("Email or address").fill(customerEmail);
  await page.getByLabel("Outcome").selectOption({ label: "Failed" });
  await expect(page.getByRole("table", { name: "Sign-ins" }).getByRole("row")).toHaveCount(11);
});
