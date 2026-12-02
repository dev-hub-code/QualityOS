import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("an executive turns a lead into a deal, and a deep discount waits for a manager", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const company = `Kiran Textiles ${id}`;
  const email = `sales-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SALES_EXECUTIVE");

  await page.goto("/platform/sales/leads");
  await page.getByRole("button", { name: "New lead" }).click();
  const lead = page.getByRole("dialog");
  await lead.getByLabel("Company").fill(company);
  await lead.getByLabel("Contact").fill("Priya Nair");
  await lead.getByLabel("Source").selectOption({ label: "Referral" });
  await lead.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: company })).toBeVisible();

  await page.getByRole("button", { name: "Record activity" }).click();
  await page.getByRole("dialog").getByLabel("What happened").fill("Wants a demo for three plants");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Wants a demo for three plants")).toBeVisible();

  await page.getByRole("button", { name: "Convert to deal" }).click();
  await page.getByRole("dialog").getByLabel("Value a year (₹)").fill("240000");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `${company} rollout` })).toBeVisible();
  await expect(page.getByText("Wants a demo for three plants")).toBeVisible();

  await page.getByRole("button", { name: "New proposal" }).click();
  const proposal = page.getByRole("dialog");
  await proposal.getByLabel("Plan").selectOption({ label: "Growth" });
  await proposal.getByLabel("Discount (%)").fill("20");
  await expect(proposal).toContainText("Needs approval: Discount: sales.");
  await proposal.getByLabel("Discount (%)").fill("5");
  await expect(proposal).toContainText("No approval needed.");
  await proposal.getByLabel("Discount (%)").fill("20");
  await proposal.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("heading", { name: /^Proposal P-/ })).toBeVisible();
  const proposalUrl = page.url();

  await page.getByRole("button", { name: "Submit" }).click();
  await expect(page.getByText("Waiting for approval")).toBeVisible();
  await expect(page.getByRole("button", { name: "Mark sent" })).toHaveCount(0);

  // The manager finds it among the approvals and agrees.
  const manager = await (await browser.newContext()).newPage();
  const managerEmail = `sales-manager-${id}@example.com`;
  await signUp(manager, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "SALES_MANAGER");
  await manager.goto(proposalUrl);
  await manager.getByRole("link", { name: /^A-/ }).click();
  await manager.getByRole("button", { name: "Approve" }).click();
  await manager.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(manager.getByRole("button", { name: "Approve" })).toHaveCount(0);

  await page.reload();
  await expect(page.getByText("Approved", { exact: true }).first()).toBeVisible();
  await page.getByRole("button", { name: "Mark sent" }).click();
  await page.getByRole("button", { name: "Accepted" }).click();
  await expect(page.getByText("Accepted, and the deal is won.")).toBeVisible();
  await page.getByRole("link", { name: /^Open deal/ }).click();
  await expect(page.getByText("Won", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "New proposal" })).toHaveCount(0);
});
