import { execFileSync } from "node:child_process";
import { readFile } from "node:fs/promises";
import { expect, test, type Page } from "@playwright/test";
import { apiCaller, PASSWORD, signUp, unique } from "./helpers";
import { enterSecondFactor, makePlatformAdmin } from "./operators";
import { fromBase32, totp } from "./second-factor";

/**
 * A plan of the test's own. Plans are shared by every organisation and test, so a test that edits the seeded ones
 * races any other run editing them: the second save is refused as a concurrent change.
 */
async function ownPlan(page: Page): Promise<{ id: string; name: string }> {
  const code = `E2E_${unique().replaceAll("-", "_").toUpperCase()}`.slice(0, 28);
  const plan = await apiCaller(page)("POST", "/platform/plans", { code, name: code });
  return { id: plan.id, name: code };
}

/** Archived plans drop out of the lists, so test plans do not pile up across runs. */
async function archive(page: Page, id: string) {
  const call = apiCaller(page);
  const plans: { id: string; version: number }[] = await call("GET", "/platform/plans");
  const plan = plans.find((found) => found.id === id)!;
  await call("POST", `/platform/plans/${id}/archive`, { version: plan.version, reason: "Test finished" });
}

test("an owner chooses a plan, a platform admin records the payment, and the plan starts", async ({ page, browser }) => {
  test.setTimeout(60_000);
  await signUp(page);

  const me: { organizations: { name: string }[] } = await apiCaller(page)("GET", "/auth/me");
  const organization = me.organizations[0].name;

  await page.goto("/settings/billing");
  await expect(page.getByText("Professional plan")).toBeVisible();
  await expect(page.getByText("Custom", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Choose Growth" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Choose Growth" }).click();
  await expect(page.getByText(/The Growth plan starts\s+once it is paid/)).toBeVisible();

  const pdf = page.waitForEvent("download");
  await page.getByRole("link", { name: "PDF" }).click();
  expect((await readFile(await (await pdf).path())).subarray(0, 5).toString()).toBe("%PDF-");

  const context = await browser.newContext();
  const admin = await context.newPage();
  const adminEmail = `admin-${unique()}@example.com`;
  await signUp(admin, adminEmail);
  makePlatformAdmin(adminEmail);
  await admin.goto("/platform/organisations");
  // The list is paged, and organisations left by earlier runs can push this one off the first page.
  await admin.getByLabel("Search name, email or GSTIN").fill(organization);
  await expect(admin.getByRole("status")).toHaveText("1 organisation, page 1");
  await admin.getByRole("row", { name: organization }).getByRole("button", { name: "Record ₹7,078.82" }).click();
  await admin.getByLabel("Bank or UTR reference").fill(`UTR-${Date.now()}`);
  await admin.getByRole("button", { name: "Save" }).click();
  await context.close();

  await page.reload();
  await expect(page.getByText("Growth plan")).toBeVisible();
  await expect(page.getByText("Payment history")).toBeVisible();
  await expect(page.getByText(/UTR-/)).toBeVisible();
});

test("a platform admin changes a price without a release", async ({ page }) => {
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const plan = await ownPlan(page);
  await page.goto("/platform/plans");
  const row = page.getByRole("row", { name: plan.name }).first();
  await page.getByRole("button", { name: `Edit ${plan.name}` }).click();
  // A new plan has no description yet, and the form needs one.
  await page.getByLabel("Description").fill("For testing price changes");
  await page.getByLabel("Monthly price (blank for custom)").fill("3111");
  await page.getByLabel("Reason").fill("Price review");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "₹3,111.00" })).toBeVisible();
  await page.getByRole("button", { name: `Edit ${plan.name}` }).click();
  await page.getByLabel("Monthly price (blank for custom)").fill("2999");
  await page.getByLabel("Reason").fill("Back to the list price");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "₹2,999.00" })).toBeVisible();
  await archive(page, plan.id);
});

test("signing in opens the Control Center for an operator and the organisation for everyone else", async ({ page, browser }) => {
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.context().clearCookies();
  await page.goto("/login");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
  // The password alone opens nothing for an operator with an authenticator: its code comes next.
  await expect(page.getByRole("heading", { name: "Enter your authenticator code" })).toBeVisible();
  await page.getByLabel("Six-digit code").fill("000000");
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("alert").filter({ hasText: "code is not right" })).toBeVisible();
  await enterSecondFactor(page);
  await expect(page).toHaveURL(/\/platform\/overview/);
  await expect(page.getByRole("heading", { name: "Overview" })).toBeVisible();

  // Already signed in: the sign-in page moves them on rather than showing the form. The app redirects mid-load.
  await page.goto("/login", { waitUntil: "commit" });
  await expect(page).toHaveURL(/\/platform\/overview/);

  const context = await browser.newContext();
  const owner = await context.newPage();
  const ownerEmail = `owner-${unique()}@example.com`;
  await signUp(owner, ownerEmail);
  await context.clearCookies();
  await owner.goto("/login");
  await owner.getByLabel("Email").fill(ownerEmail);
  await owner.getByLabel("Password").fill(PASSWORD);
  await owner.getByRole("button", { name: "Sign in" }).click();
  await expect(owner).toHaveURL(/\/dashboard$/);
  await context.close();
});

test("an operator may use the Control Center without an authenticator, set one up, and have it reset", async ({ page }) => {
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, false);

  await page.goto("/platform/dashboard");
  await expect(page.getByRole("heading", { name: "Dashboard" })).toBeVisible();
  await page.goto("/settings");
  await expect(page.getByRole("heading", { name: "Two-factor authentication" })).toBeVisible();
  await page.getByLabel("Your password").fill(PASSWORD);
  await page.getByRole("button", { name: "Show the code to scan" }).click();
  await expect(page.getByRole("img", { name: "Code for your authenticator app" })).toBeVisible();
  const key = (await page.getByTestId("second-factor-secret").textContent()) ?? "";
  await page.getByLabel("Six-digit code from the app").fill("000000");
  await page.getByRole("button", { name: "Confirm" }).click();
  await expect(page.getByRole("alert").filter({ hasText: "code is not right" })).toBeVisible();
  await page.getByLabel("Six-digit code from the app").fill(totp(fromBase32(key)));
  await page.getByRole("button", { name: "Confirm" }).click();
  await page.getByRole("button", { name: "I have saved them" }).click();
  await expect(page.getByText("On. Signing in asks for a code")).toBeVisible();

  await page.goto("/platform/operators");
  await page.getByLabel("Name or email").fill(email);
  await expect(page.getByRole("row", { name: email })).toContainText("Set up");
  await page.getByRole("row", { name: email }).getByRole("button", { name: "Reset authenticator" }).click();
  await page.getByLabel("Reason").fill("Lost phone");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row", { name: email })).toContainText("Not set up");
});

test("an open invoice offers online payment only when a gateway is set up", async ({ page }) => {
  await signUp(page);
  const gateway = { available: false, mode: "sandbox" };
  await page.route("**/api/v1/subscription/payment-gateway", (route) =>
    route.fulfill({ json: { success: true, data: gateway } }),
  );
  await page.goto("/settings/billing");
  await page.getByRole("button", { name: "Choose Growth" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Choose Growth" }).click();
  await expect(page.getByText(/The Growth plan starts\s+once it is paid/)).toBeVisible();
  await expect(page.getByRole("button", { name: /online/ })).toHaveCount(0);

  gateway.available = true;
  await page.reload();
  await expect(page.getByText("Test mode: no real money moves.")).toBeVisible();
  await expect(page.getByRole("button", { name: /Pay .* online/ })).toBeVisible();
});

test("paying online opens Razorpay's checkout with the server's order, and the server says what happened", async ({
  page,
}) => {
  await signUp(page);
  await page.route("**/api/v1/subscription/payment-gateway", (route) =>
    route.fulfill({ json: { success: true, data: { available: true, mode: "sandbox" } } }),
  );
  await page.route("**/api/v1/subscription/invoices/*/checkout", (route) =>
    route.fulfill({
      json: {
        success: true,
        data: {
          orderId: "QOS-e2e",
          gatewayOrderId: "order_e2e",
          keyId: "rzp_test_e2e",
          amount: 707882,
          currency: "INR",
          name: "ProductionOS",
          description: "Invoice BILL-1",
          customerName: "Asha Rao",
          customerEmail: "asha@example.com",
          mode: "sandbox",
        },
      },
    }),
  );
  // Razorpay's script, replaced by one that records what it was given and reports a payment at once.
  await page.route("https://checkout.razorpay.com/v1/checkout.js", (route) =>
    route.fulfill({
      contentType: "application/javascript",
      body: `window.Razorpay = function (options) {
        window.opened = options;
        return { open: function () { setTimeout(options.handler, 10); }, on: function () {} };
      };`,
    }),
  );
  let confirmed = "";
  await page.route("**/api/v1/subscription/gateway-orders/*/confirm", (route) => {
    confirmed = new URL(route.request().url()).pathname;
    return route.fulfill({ json: { success: true, data: { status: "PAID" } } });
  });

  await page.goto("/settings/billing");
  await page.getByRole("button", { name: "Choose Growth" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Choose Growth" }).click();
  await page.getByRole("button", { name: /Pay .* online/ }).click();

  await expect(page.getByRole("status").filter({ hasText: "Payment received. Thank you." })).toBeVisible();
  // Checkout got the public key and Razorpay's order, and the server was asked about our order.
  const opened = await page.evaluate(() => (window as unknown as { opened: Record<string, unknown> }).opened);
  expect(opened).toMatchObject({ key: "rzp_test_e2e", order_id: "order_e2e", amount: 707882, currency: "INR" });
  expect(confirmed).toMatch(/\/gateway-orders\/QOS-e2e\/confirm$/);
});

test("an operator of a platform organisation has no workspace to land in", async ({ page }) => {
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  execFileSync("docker", [
    "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c",
    `DELETE FROM subscriptions WHERE tenant_id = (SELECT m.tenant_id FROM tenant_memberships m JOIN users u ON u.id = m.user_id WHERE u.email = '${email}')`,
  ]);

  await page.goto("/dashboard");
  await expect(page).toHaveURL(/\/platform\/overview/);

  await page.getByRole("link", { name: "Account settings" }).click();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(page.getByRole("heading", { name: "Your password" })).toBeVisible();
});

test("the platform console is closed to everyone else", async ({ page }) => {
  await signUp(page);
  await expect(page.getByRole("link", { name: "Control Center" })).toHaveCount(0);
  for (const path of ["plans", "dashboard", "organisations", "organisations/export"]) {
    expect((await page.request.get(`/api/v1/platform/${path}`)).status()).toBe(403);
  }
  await page.goto("/platform/dashboard");
  await expect(page.getByText("You do not have access to the Control Center.")).toBeVisible();
});

test("a platform admin runs a plan and finds a customer from the Control Center", async ({ page, browser }) => {
  test.setTimeout(60_000);
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const context = await browser.newContext();
  const customerPage = await context.newPage();
  const customer = `customer-${unique()}@example.com`;
  await signUp(customerPage, customer);
  await context.close();

  await page.goto("/dashboard");
  await page.getByRole("link", { name: "Control Center" }).click();
  await expect(page.getByRole("heading", { name: "Overview" })).toBeVisible();
  await page.getByRole("navigation", { name: "Control Center" }).getByRole("link", { name: "Dashboard", exact: true }).click();
  await expect(page.getByText("MRR", { exact: true })).toBeVisible();
  await expect(page.getByText("Subscriptions by plan")).toBeVisible();
  await page.getByLabel("Period").selectOption("LAST_7");
  await expect(page.getByRole("navigation", { name: "Control Center" })).toBeVisible();

  const code = `E2E_${unique().replaceAll("-", "_").toUpperCase()}`.slice(0, 28);
  await page.getByRole("link", { name: "Plans", exact: true }).click();
  await page.getByRole("button", { name: "New plan" }).click();
  await page.getByLabel("Code, such as GROWTH_PLUS").fill(code);
  await page.getByLabel("Name").fill(code);
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("button", { name: `Activate ${code}` }).click();
  await page.getByLabel("Reason").fill("Launch");
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("button", { name: `Archive ${code}` }).click();
  await page.getByLabel("Reason").fill("Launched by mistake");
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("link", { name: code }).click();
  await expect(page.getByText("Launched by mistake")).toBeVisible();

  await page.getByRole("link", { name: "Organisations" }).click();
  await page.getByLabel("Search name, email or GSTIN").fill(customer);
  await expect(page.getByRole("status")).toHaveText("1 organisation, page 1");
  await page.getByRole("row").nth(1).getByRole("link").click();
  await expect(page.getByText(customer)).toBeVisible();
  await expect(page.getByText("Figures only.")).toBeVisible();
});

test("billing fits a phone", async ({ page }) => {
  await signUp(page);
  await page.setViewportSize({ width: 390, height: 800 });
  await page.goto("/settings/billing");
  await expect(page.getByText("Choose Growth")).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
});

test("a platform admin suspends a customer, brings them back, and reconciles a payment", async ({ page, browser }) => {
  test.setTimeout(60_000);
  const ownerEmail = `billing-${unique()}@example.com`;
  await signUp(page, ownerEmail);
  const me: { organizations: { name: string }[] } = await apiCaller(page)("GET", "/auth/me");
  const organization = me.organizations[0].name;

  const context = await browser.newContext();
  const admin = await context.newPage();
  const adminEmail = `admin-${unique()}@example.com`;
  await signUp(admin, adminEmail);
  makePlatformAdmin(adminEmail);

  await admin.goto("/platform/subscriptions");
  await admin.getByLabel("Search").fill(ownerEmail);
  await admin.getByRole("link", { name: organization }).click();

  await admin.getByRole("button", { name: "Suspend" }).click();
  await admin.getByLabel("Reason").fill("Awaiting confirmation of the account holder");
  await admin.getByRole("button", { name: "Save" }).click();
  await expect(admin.getByText(/Suspended on .*Awaiting confirmation of the account holder/)).toBeVisible();
  await page.reload();
  await expect(page).toHaveURL(/login/);

  await admin.getByRole("button", { name: "Reactivate" }).click();
  await admin.getByLabel("Reason").fill("Confirmed by phone");
  await admin.getByRole("button", { name: "Save" }).click();
  await expect(admin.getByRole("button", { name: "Suspend" })).toBeVisible();

  await admin.goto("/platform/organisations");
  await admin.getByLabel("Search name, email or GSTIN").fill(ownerEmail);
  await admin.getByRole("row", { name: organization }).getByRole("button", { name: "Raise invoice" }).click();
  await admin.getByRole("dialog").getByLabel("Plan").selectOption({ label: "Growth" });
  await admin.getByLabel("Billing period").selectOption("MONTHLY");
  await admin.getByLabel("Reason").fill("Moving from trial");
  await admin.getByRole("button", { name: "Save" }).click();
  await admin.getByRole("alertdialog").getByRole("button", { name: "Raise invoice" }).click();

  await admin.goto("/platform/invoices");
  await admin.getByLabel("Invoice or organisation").fill(organization);
  const row = admin.getByRole("row", { name: organization });
  await row.getByRole("button", { name: "View" }).click();
  await expect(admin.getByText("Taxable value")).toBeVisible();
  await admin.keyboard.press("Escape");
  await row.getByRole("button", { name: "Record payment" }).click();
  const utr = `UTR-${Date.now()}`;
  await admin.getByLabel("Bank or UTR reference").fill(utr);
  await admin.getByLabel("Payment method").selectOption("UPI");
  await admin.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "paid", exact: true })).toBeVisible();

  await admin.goto("/platform/payments");
  await admin.getByLabel("UTR, invoice or organisation").fill(utr);
  await expect(admin.getByRole("row", { name: organization })).toContainText(adminEmail);
  await context.close();
});

test("a platform admin defines a feature, puts it on a plan, and reads usage and analytics", async ({ page }) => {
  test.setTimeout(60_000);
  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const code = `E2E_${Date.now()}`;
  const plan = await ownPlan(page);

  await page.goto("/platform/features");
  await expect(page.getByRole("row", { name: /Dashboards and reports/ }).first()).toContainText("Restricted by the app");
  await page.getByRole("button", { name: "New feature" }).click();
  await page.getByLabel("Code, such as PRIORITY_SUPPORT").fill(code);
  await page.getByLabel("Name").fill(`Support ${code}`);
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText(/cannot restrict this feature/)).toBeVisible();
  await page.getByLabel(/My team delivers this feature/).check();
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row", { name: code }).first()).toContainText("Delivered by your team");

  await page.getByRole("button", { name: `Support ${code} on ${plan.name}: not included` }).click();
  await page.getByLabel(/Reason/).fill("Testing the catalogue");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("button", { name: `Support ${code} on ${plan.name}: included` })).toBeVisible();

  await page.getByRole("button", { name: `Support ${code} on ${plan.name}: included` }).click();
  await page.getByLabel(/Reason/).fill("Finished testing");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("button", { name: `Support ${code} on ${plan.name}: not included` })).toBeVisible();
  await page.getByRole("row", { name: code }).first().getByRole("button", { name: "Deactivate" }).click();
  await page.getByLabel("Reason").fill("Finished testing");
  await page.getByRole("button", { name: "Save" }).click();
  await archive(page, plan.id);

  await page.goto("/platform/usage");
  await expect(page.getByRole("status")).toContainText("page 1");
  await page.getByRole("button", { name: "History" }).first().click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");

  await page.goto("/platform/analytics");
  await expect(page.getByText("Revenue churn")).toBeVisible();
  const csv = page.waitForEvent("download");
  await page.getByRole("link", { name: "Export CSV" }).click();
  expect((await readFile(await (await csv).path())).toString()).toContain("MRR (INR)");
});

test("a critical action asks for the password again, continues, and shows in the audit log", async ({ page, browser }) => {
  test.setTimeout(60_000);
  const email = `root-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, false);
  const other = await browser.newContext();
  const colleague = `colleague-${unique()}@example.com`;
  await signUp(await other.newPage(), colleague);
  await other.close();

  await page.goto("/platform/operators");
  await page.getByLabel("Name or email").fill(email);
  await expect(page.getByRole("row", { name: email })).toBeVisible();
  await page.getByRole("button", { name: "Add operator" }).click();
  await page.getByLabel("Email of an existing, confirmed account").fill(colleague);
  await page.getByLabel("Role").selectOption("SUPPORT_MANAGER");
  await page.getByLabel("Reason").fill("Joined the billing team");
  await page.getByRole("button", { name: "Save" }).click();

  await page.getByLabel("Password", { exact: true }).fill("not the password");
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("alert").filter({ hasText: "That password is not right." })).toBeVisible();
  await page.getByLabel("Password", { exact: true }).fill(PASSWORD);
  await page.getByRole("button", { name: "Continue" }).click();
  await page.getByLabel("Name or email").fill(colleague);
  await expect(page.getByRole("row", { name: colleague })).toContainText("Support");

  // The colleague's row names who added them.
  await expect(page.getByRole("row", { name: colleague })).toContainText(`by ${email}`);
  await page.getByLabel("Name or email").fill(email);
  await page.getByRole("row", { name: email }).getByRole("link", { name: "Activity" }).click();
  await expect(page.getByRole("row", { name: /OPERATOR_ADDED/ })).toContainText("Joined the billing team");
  for (const path of ["notifications", "email-logs", "jobs"]) {
    const response = page.waitForResponse((reply) => reply.url().includes(`/api/v1/platform/${path}`));
    await page.goto(`/platform/${path}`);
    expect((await response).ok()).toBe(true);
  }
  await expect(page.getByRole("row", { name: /notification-delivery/ })).toBeVisible();
});

test("an operator posts an announcement and keeps a private support ticket", async ({ page, browser }) => {
  test.setTimeout(60_000);
  const other = await browser.newContext();
  const customer = await other.newPage();
  await signUp(customer);
  const me: { organizations: { name: string }[] } = await apiCaller(customer)("GET", "/auth/me");
  const organisation = me.organizations[0].name;

  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  const title = `Maintenance ${unique()}`;
  await page.goto("/platform/announcements");
  await page.getByRole("button", { name: "New announcement" }).click();
  await page.getByLabel("Title").fill(title);
  await page.getByLabel("Message").fill("Back by six.");
  await page.getByLabel(/Also email every member/).check();
  await page.getByLabel("Reason").fill("Planned work");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row", { name: title })).toContainText("emailed");

  await customer.goto("/dashboard");
  await expect(customer.getByText(title)).toBeVisible();
  await customer.getByRole("button", { name: "Dismiss" }).first().click();

  await page.goto("/platform/support");
  await page.getByLabel("Find an organisation").fill(organisation);
  await page.getByRole("button", { name: organisation }).click();
  await page.getByRole("button", { name: "New ticket" }).click();
  await page.getByLabel("Subject").fill("Renewal question");
  await page.getByLabel("First internal note").fill("Asked about annual billing.");
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("row", { name: "Renewal question" }).getByRole("link", { name: /Renewal question/ }).click();
  await expect(page.getByText("Asked about annual billing.")).toBeVisible();

  await page.goto("/platform/settings");
  await expect(page.getByRole("button", { name: "Edit settings" })).toBeVisible();

  await page.goto("/platform/announcements");
  await page.getByRole("row", { name: title }).getByRole("button", { name: "Edit" }).click();
  await page.getByLabel("Active").uncheck();
  await page.getByLabel("Reason").fill("Finished testing");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row", { name: title })).toContainText("Inactive");
  await other.close();
});

test("a customer raises a support request and reads support's reply, never the internal note", async ({
  page,
  browser,
}) => {
  test.setTimeout(60_000);
  const other = await browser.newContext();
  const customer = await other.newPage();
  await signUp(customer);
  const subject = `Labels missing ${unique()}`;
  await customer.goto("/support");
  await customer.getByRole("button", { name: "New request" }).click();
  await customer.getByRole("dialog").getByLabel("Subject").fill(subject);
  await customer.getByRole("dialog").getByLabel("How can we help?").fill("The label printer prints nothing.");
  await customer.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(customer.getByRole("heading", { name: subject })).toBeVisible();
  const requestUrl = customer.url();

  const email = `admin-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  await page.goto("/platform/support");
  await page.getByRole("tab", { name: "All tickets" }).click();
  await page.getByLabel("Number or words").fill(subject);
  const row = page.getByRole("row", { name: subject });
  await expect(row).toContainText("from customer");
  await row.getByRole("link", { name: new RegExp(subject) }).click();
  await page.getByRole("button", { name: "Add note" }).click();
  await page.getByLabel("Internal note", { exact: true }).fill("Probably the driver again");
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("button", { name: "Reply to customer" }).click();
  await page
    .getByRole("dialog", { name: "Reply to the customer" })
    .getByRole("textbox")
    .fill("Please reinstall the printer driver.");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("· seen by the customer")).toHaveCount(2);

  await customer.goto(requestUrl);
  await expect(customer.getByText("Please reinstall the printer driver.")).toBeVisible();
  await expect(customer.getByText("ProductionOS support", { exact: false })).toBeVisible();
  await expect(customer.getByText("Probably the driver again")).toHaveCount(0);
  await customer.getByLabel("Your reply").fill("That fixed it, thank you.");
  await customer.getByRole("button", { name: "Send reply" }).click();
  await expect(customer.getByText("That fixed it, thank you.")).toBeVisible();
  await other.close();
});
