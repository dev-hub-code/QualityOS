import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function sql(statement: string) {
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c", statement]);
}

test("a customer rates a resolved request, and Support sees the rating on the ticket", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `owner-${unique()}@example.com`);
  const subject = `Export stops ${unique()}`;
  const raised = await apiCaller(customer)("POST", "/support/tickets", { subject, message: "It stops halfway." });
  const id = raised.id as string;

  // Not resolved yet: nothing to rate.
  await customer.goto(`/support/${id}`);
  await expect(customer.getByRole("heading", { name: subject })).toBeVisible();
  await expect(customer.getByRole("group", { name: "Rating" })).toHaveCount(0);

  sql(`UPDATE support_tickets SET status = 'RESOLVED' WHERE id = '${id}'`);
  await customer.reload();
  await customer.getByRole("button", { name: "2 Poor" }).click();
  await customer.getByLabel("Anything to add? (optional)").fill("It took a week");
  await customer.getByRole("button", { name: "Send rating" }).click();
  await expect(customer.getByRole("button", { name: "Change rating" })).toBeVisible();
  await expect(customer.getByRole("button", { name: "2 Poor" })).toHaveAttribute("aria-pressed", "true");

  const rootEmail = `root-${unique()}@example.com`;
  await signUp(page, rootEmail);
  makePlatformAdmin(rootEmail);
  await page.goto(`/platform/support/tickets/${id}`);
  const rating = page.locator('[data-slot="card"]').filter({ hasText: "Customer's rating" });
  await expect(rating).toContainText("2 of 5, Poor");
  await expect(rating).toContainText("It took a week");
});
