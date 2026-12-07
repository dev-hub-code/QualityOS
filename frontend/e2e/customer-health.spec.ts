import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function sql(statement: string) {
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c", statement]);
}

test("a paying customer whose cancellation ends soon is at risk, and someone takes it on", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `owner-${unique()}@example.com`);
  const me = await apiCaller(customer)("GET", "/auth/me");
  const organisation = (await apiCaller(customer)("GET", `/organizations/${me.tenantId}`)).name;
  sql(`UPDATE subscriptions SET status = 'ACTIVE', cancelled_at = now(),
         current_period_ends_at = now() + interval '10 days',
         plan_id = (SELECT id FROM subscription_plans WHERE code = 'ENTERPRISE')
       WHERE tenant_id = '${me.tenantId}'`);
  sql("SELECT control_center.customer_health_assess()");

  const rootEmail = `root-${unique()}@example.com`;
  await signUp(page, rootEmail);
  makePlatformAdmin(rootEmail);
  await page.goto("/platform/customer-health");
  await page.getByLabel("Organisation").fill(organisation);
  const row = page.getByRole("row", { name: new RegExp(organisation) });
  await expect(row).toContainText("At risk");
  await expect(row).toContainText("Cancelled, and access ends within 30 days");

  await row.getByRole("button", { name: "Take it on" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Who follows it up").selectOption({ index: 1 });
  await dialog.getByLabel("Note").fill("Call about renewing");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(row).toContainText("Call about renewing");

  await row.getByRole("link", { name: organisation }).click();
  await expect(page).toHaveURL(new RegExp(`/platform/organisations/${me.tenantId}$`));
  await expect(page.getByRole("list", { name: "Reasons" })).toContainText("Cancelled, and access ends within 30 days");
  await expect(page.locator("p").filter({ hasText: /^Followed up by/ })).toContainText("Call about renewing");
});
