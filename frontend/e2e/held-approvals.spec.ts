import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a credit note above the refund limit waits for a second person, then is issued", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `owner-${unique()}@example.com`);
  const me = await apiCaller(customer)("GET", "/auth/me");
  const billingEmail = `billing-${unique()}@example.com`;
  await signUp(page, billingEmail);
  makePlatformAdmin(billingEmail, true, true, "BILLING_ADMIN");
  const root = await (await browser.newContext()).newPage();
  const rootEmail = `root-${unique()}@example.com`;
  await signUp(root, rootEmail);
  makePlatformAdmin(rootEmail);

  // An invoice large enough that taking most of it back is above the default ₹25,000.
  const call = apiCaller(page);
  const organisation = `/platform/organisations/${me.tenantId}`;
  const plan = (await call("GET", "/platform/plans")).find(
    (p: { code: string }) => p.code === "GROWTH",
  );
  const invoice = await call("POST", `${organisation}/invoices`, {
    planId: plan.id,
    cycle: "ANNUAL",
    amount: "30000",
    reason: "Annual terms",
  });
  await call("POST", `${organisation}/invoices/${invoice.id}/payments`, {
    reference: `UTR-${unique()}`,
    amount: "35400.00",
    failed: false,
    method: "UPI",
    paidOn: new Date().toISOString().slice(0, 10),
    notes: "Checked",
  });

  await page.goto(`${organisation}`);
  const held = page.getByRole("list", { name: "Held for approval" });
  await expect(
    page.getByText(/above ₹25,000(\.00)? wait for a second Billing Admin/),
  ).toBeVisible();
  await page.getByRole("button", { name: "Credit note" }).click();
  await page.getByLabel(/Amount before GST/).fill("26000");
  await page.getByLabel("Reason").fill("Charged twice");
  await page.getByLabel("Refund", { exact: true }).selectOption("BANK");
  await page
    .getByLabel("Bank reference, for a bank transfer")
    .fill(`BANK-${unique()}`);
  await page
    .getByLabel("Date of the bank transfer")
    .fill(new Date(Date.now() - 86_400_000).toISOString().slice(0, 10));
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(held).toContainText("Waiting for approval");
  await expect(held).toContainText("Credit note of");

  // Another person approves; it is issued as they did it.
  const waiting = (
    await call("GET", `/platform/held-actions?tenantId=${me.tenantId}`)
  )[0];
  await apiCaller(root)(
    "POST",
    `/control-center/approvals/${waiting.approvalId}/decision`,
    {
      decision: "APPROVED",
      note: "Checked the statement",
    },
  );
  await page.reload();
  await expect(held).toContainText("Done: Issued credit note CN-");
});
