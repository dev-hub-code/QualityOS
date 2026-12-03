import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a dataset opened by its owners is reported on, charted and exported", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const id = unique();
  const roleCode = `ANALYST_${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_").slice(0, 40);
  const roleName = `Analyst ${id}`;

  // A Super Admin makes a fresh analyst role, which starts with no dataset.
  const rootEmail = `ds-root-${id}@example.com`;
  await signUp(page, rootEmail);
  makePlatformAdmin(rootEmail);
  await page.goto("/platform/overview");
  const created = await apiCaller(page)("POST", "/control-center/roles", {
    code: roleCode,
    name: roleName,
    permissions: ["PLATFORM_ANALYTICS_VIEW", "PLATFORM_ANALYTICS_EXPORT", "CC_TASK_CREATE"],
    reason: "Analysts",
  });
  expect(created?.code).toBe(roleCode);

  const analyst = await (await browser.newContext()).newPage();
  const analystEmail = `ds-analyst-${id}@example.com`;
  await signUp(analyst, analystEmail);
  makePlatformAdmin(analystEmail, true, true, roleCode);
  await analyst.goto("/platform/reports/new");
  await expect(analyst.getByText("No dataset is open to you yet")).toBeVisible();

  // The data lead asks for revenue to be opened to the role.
  const lead = await (await browser.newContext()).newPage();
  const leadEmail = `ds-lead-${id}@example.com`;
  await signUp(lead, leadEmail);
  makePlatformAdmin(leadEmail, true, true, "SENIOR_DATA_SCIENTIST");
  await lead.goto("/platform/datasets");
  await lead.locator('[data-slot="card"]').filter({ hasText: "Customers and revenue" })
    .getByRole("button", { name: "Ask to open" }).click();
  const ask = lead.getByRole("dialog");
  await ask.getByLabel("To the role").selectOption({ label: roleName });
  await ask.getByLabel("Reason").fill("Monthly revenue review");
  await ask.getByRole("button", { name: "Save" }).click();
  await expect(ask).toHaveCount(0);
  const requested = lead.getByRole("table", { name: "Dataset access" }).getByRole("row").filter({ hasText: roleName });
  await expect(requested).toContainText("Waiting for the owner");
  await expect(requested.getByRole("button", { name: "Open" })).toHaveCount(0);

  // Billing owns revenue, and opens it.
  const finance = await (await browser.newContext()).newPage();
  const financeEmail = `ds-finance-${id}@example.com`;
  await signUp(finance, financeEmail);
  makePlatformAdmin(financeEmail, true, true, "BILLING_ADMIN");
  await finance.goto("/platform/datasets");
  const waiting = finance.getByRole("table", { name: "Dataset access" }).getByRole("row").filter({ hasText: roleName });
  await waiting.getByRole("button", { name: "Open", exact: true }).click();
  const decide = finance.getByRole("dialog");
  await decide.getByLabel("Note").fill("For the review");
  await decide.getByRole("button", { name: "Save" }).click();
  await expect(waiting).toContainText("Open");

  // The analyst builds a line of revenue by month, previews it and saves it.
  await analyst.goto("/platform/reports");
  await analyst.getByRole("link", { name: "New report" }).click();
  await expect(analyst.getByLabel("Dataset", { exact: true })).toHaveValue("CUSTOMERS");
  await analyst.getByLabel("A figure for each value of a column").check();
  await analyst.getByLabel("For each", { exact: true }).selectOption("month");
  await analyst.getByLabel("Figure", { exact: true }).selectOption("SUM");
  await analyst.getByLabel("Of", { exact: true }).selectOption("invoiced");
  await analyst.getByLabel("Chart", { exact: true }).selectOption("LINE");
  await analyst.getByRole("button", { name: "Preview" }).click();
  await expect(analyst.getByText(/rows of the dataset from/)).toBeVisible();
  await expect(analyst.getByRole("img", { name: /Total invoiced by month/ })).toBeVisible();
  await analyst.getByLabel("Name", { exact: true }).fill(`Revenue ${id}`);
  await analyst.getByRole("button", { name: "Save report" }).click();
  await expect(analyst.getByRole("heading", { name: `Revenue ${id}`, level: 1 })).toBeVisible();
  await expect(analyst.getByRole("table", { name: "Report figures" })).toBeVisible();

  // Exported with a reason, logged, and downloadable by its maker.
  await analyst.getByRole("button", { name: "Export CSV" }).click();
  const exportDialog = analyst.getByRole("dialog");
  await exportDialog.getByLabel("Reason").fill("Board pack");
  await exportDialog.getByRole("button", { name: "Save" }).click();
  const download = analyst.waitForEvent("download");
  await analyst.getByRole("status").getByRole("link", { name: /Download/ }).click();
  expect((await download).suggestedFilename()).toMatch(/^rp-\d+-.*\.csv$/);
  await analyst.goto("/platform/reports");
  await expect(analyst.getByRole("table", { name: "Exports" }).getByRole("row").filter({ hasText: "Board pack" }))
    .toContainText("Download");
});
