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

test("a segment narrows a report, and a forecast carries on its line", async ({ page }) => {
  test.setTimeout(120_000);
  const id = unique();
  // A Super Admin reads every dataset.
  const email = `seg-root-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.goto("/platform/segments/new");
  await expect(page.getByLabel("Dataset", { exact: true })).toHaveValue("CUSTOMERS");
  await page.getByRole("button", { name: "Add a condition" }).click();
  await page.getByLabel("Condition 1 column").selectOption("organisation");
  await page.getByLabel("Condition 1 comparison").selectOption("NOT_EMPTY");
  // A segment is made from columns, never from other segments.
  await expect(page.getByLabel("Condition 1 comparison").locator("option", { hasText: "is in segment" })).toHaveCount(0);
  await page.getByRole("button", { name: "Preview" }).click();
  await expect(page.getByRole("table", { name: "Segment members" })).toBeVisible();
  await page.getByLabel("Name", { exact: true }).fill(`Every organisation ${id}`);
  await page.getByRole("button", { name: "Save segment" }).click();
  await expect(page.getByRole("heading", { name: `Every organisation ${id}`, level: 1 })).toBeVisible();
  await expect(page.getByRole("table", { name: "Segment members" })).toBeVisible();
  await expect(page.getByText(/^SG-\d{6}/)).toBeVisible();

  await page.goto("/platform/reports/new");
  await page.getByLabel("A figure for each value of a column").check();
  await page.getByLabel("For each", { exact: true }).selectOption("month");
  await page.getByLabel("Chart", { exact: true }).selectOption("LINE");
  await page.getByLabel("Forecast", { exact: true }).selectOption("3");
  await page.getByRole("button", { name: "Add a condition" }).click();
  await page.getByLabel("Condition 1 column").selectOption("organisation");
  await page.getByLabel("Condition 1 comparison").selectOption("IN_SEGMENT");
  // A new operator sees only their own segment.
  await page.getByLabel("Condition 1 segment").selectOption({ index: 1 });
  await expect(page.getByLabel("Condition 1 segment").locator("option:checked")).toContainText(`Every organisation ${id}`);
  await page.getByRole("button", { name: "Preview" }).click();
  // Every organisation counts 0 in a month it did not exist, so a year of months is enough history.
  await expect(page.getByText(/Forecast for 3 months: a straight line through the 11 complete months/)).toBeVisible();
  await expect(page.getByRole("img", { name: /the last 3 forecast/ })).toBeVisible();
  await expect(page.getByRole("table", { name: "Report figures" }).getByText("Forecast", { exact: true })).toHaveCount(3);
  await page.getByLabel("Name", { exact: true }).fill(`Organisations ahead ${id}`);
  await page.getByRole("button", { name: "Save report" }).click();
  await expect(page.getByRole("heading", { name: `Organisations ahead ${id}`, level: 1 })).toBeVisible();
  // The builder's page may stay mounted, hidden, behind the report's.
  await expect(page.getByText(/Forecast for 3 months/).filter({ visible: true })).toHaveCount(1);
  await page.getByRole("button", { name: "Export CSV" }).click();
  await expect(page.getByRole("dialog").getByLabel(/Include the forecast/)).toBeVisible();
});

test("a report splits each month by plan, and is exported on a schedule", async ({ page }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `split-root-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.goto("/platform/reports/new");
  await page.getByLabel("A figure for each value of a column").check();
  await page.getByLabel("For each", { exact: true }).selectOption("month");
  await page.getByLabel("Split by", { exact: true }).selectOption("plan");
  await page.getByLabel("Chart", { exact: true }).selectOption("LINE");
  // One line for each plan: a forecast follows a single line, so it is not offered.
  await expect(page.getByLabel("Forecast", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Preview" }).click();
  await expect(page.getByText(/split by plan/)).toBeVisible();
  await expect(page.getByRole("img", { name: /Rows by month, one line for each of \d+ values/ })).toBeVisible();
  await expect(page.getByRole("list", { name: "Legend" })).toBeVisible();
  await expect(page.getByRole("table", { name: "Report figures" }).getByRole("columnheader", { name: "Month" })).toBeVisible();
  await page.getByLabel("Name", { exact: true }).fill(`Organisations by plan ${id}`);
  await page.getByRole("button", { name: "Save report" }).click();
  await expect(page.getByRole("heading", { name: `Organisations by plan ${id}`, level: 1 })).toBeVisible();

  // Scheduled for oneself, with a reason recorded on each export.
  await expect(page.getByText(/Not scheduled for you/).filter({ visible: true })).toBeVisible();
  await page.getByRole("button", { name: "Schedule", exact: true }).filter({ visible: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("How often").selectOption("MONTHLY");
  await dialog.getByLabel("Each monthly run covers").selectOption("3");
  await dialog.getByLabel("Reason, recorded with each export").fill("Monthly plan review");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(
    page.getByText("Monthly, on the 1st at 9:00 am India time, covering the last 3 complete months.").filter({ visible: true }),
  ).toBeVisible();
  await expect(page.getByText(/^Next run /).filter({ visible: true })).toBeVisible();

  await page.goto("/platform/report-schedules");
  const yours = page.getByRole("table", { name: "Your schedules" });
  await expect(yours.getByRole("link", { name: new RegExp(`Organisations by plan ${id}`) })).toBeVisible();
  await expect(yours.getByText("Active")).toBeVisible();
  await yours.getByRole("button", { name: "Stop" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Stop schedule" }).click();
  await expect(page.getByText("You have no report schedules.")).toBeVisible();
});
