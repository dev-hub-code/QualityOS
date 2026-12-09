import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function sql(statement: string) {
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c", statement]);
}

test("support writes an article, another publishes it, and it helps a customer's ticket", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const title = `Import a spreadsheet ${id}`;
  // A ticket is offered its category's 20 most helpful articles; copies of this one left by earlier runs would crowd
  // out the new one, which has helped nobody yet.
  sql(`UPDATE control_center.kb_articles a SET retired_at = now(), retired_note = 'Left by an earlier test run'
       WHERE a.retired_at IS NULL AND EXISTS (SELECT 1 FROM control_center.kb_versions v
                                             WHERE v.article_id = a.id AND v.title LIKE 'Import a spreadsheet %')`);
  const writerEmail = `kb-writer-${id}@example.com`;
  await signUp(page, writerEmail);
  makePlatformAdmin(writerEmail, true, true, "SUPPORT_ENGINEER");

  await page.goto("/platform/knowledge-base");
  await page.getByRole("button", { name: "Write an article" }).click();
  const write = page.getByRole("dialog");
  await write.getByLabel("Title").fill(title);
  await write.getByLabel("Category").selectOption({ label: "Data and imports" });
  await write.getByLabel("Summary, in a line or two").fill("Use the CSV template from the import page.");
  await write.getByLabel("Article").fill("Download the template, fill one row per material, then upload it.");
  await write.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: title, level: 1 })).toBeVisible();
  const articleUrl = page.url();
  await page.getByRole("button", { name: "Ask to publish" }).click();
  await expect(page.getByText("Waiting to be published", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Publish" })).toHaveCount(0);

  const senior = await (await browser.newContext()).newPage();
  const seniorEmail = `kb-senior-${id}@example.com`;
  await signUp(senior, seniorEmail);
  makePlatformAdmin(seniorEmail, true, true, "SENIOR_SUPPORT_ENGINEER");
  await senior.goto(articleUrl);
  await senior.getByRole("button", { name: "Publish" }).click();
  await expect(senior.getByText("What customers read")).toBeVisible();
  await expect(senior.getByText("Published", { exact: true }).first()).toBeVisible();

  // A customer finds it before asking, and asks anyway.
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `kb-customer-${id}@example.com`);
  await customer.goto("/support");
  await customer.getByLabel("Search help articles").fill(id);
  await customer.getByRole("link", { name: title }).click();
  await expect(customer.getByText("Download the template, fill one row per material")).toBeVisible();
  await customer.goto("/support");
  await customer.getByRole("button", { name: "New request" }).click();
  await customer.getByRole("dialog").getByLabel("Subject").fill(`Upload stops ${id}`);
  await customer.getByRole("dialog").getByLabel("How can we help?").fill("The import stops halfway.");
  await customer.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(customer).toHaveURL(/\/support\/[0-9a-f-]{36}$/);
  const ticketId = customer.url().split("/").pop()!;
  sql(`UPDATE control_center.ticket_details SET category = 'DATA' WHERE ticket_id = '${ticketId}'`);

  await page.goto(`/platform/support/tickets/${ticketId}`);
  const articles = page.getByRole("list", { name: "Articles for this ticket" });
  await expect(articles).toContainText(title);
  await articles.getByRole("listitem").filter({ hasText: title }).getByRole("button", { name: "Send to customer" }).click();
  await expect(page.getByRole("dialog").getByLabel("Reply to the customer")).toHaveValue(new RegExp(`This article should help: ${title}`));
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(articles.getByRole("listitem").filter({ hasText: title })).toContainText("helped 1 ticket");

  await customer.reload();
  await expect(customer.getByText(`This article should help: ${title}`)).toBeVisible();
});
