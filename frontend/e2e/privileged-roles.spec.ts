import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a privileged role is held once a second Super Admin approves it, for 90 days", async ({
  page,
  browser,
}) => {
  test.setTimeout(60_000);
  const first = `first-${unique()}@example.com`;
  await signUp(page, first);
  makePlatformAdmin(first);
  const other = await (await browser.newContext()).newPage();
  const second = `second-${unique()}@example.com`;
  await signUp(other, second);
  makePlatformAdmin(second);
  const joiner = await (await browser.newContext()).newPage();
  const colleague = `finance-${unique()}@example.com`;
  await signUp(joiner, colleague);

  await page.goto("/platform/operators");
  await page.getByRole("button", { name: "Add operator" }).click();
  await page
    .getByLabel("Email of an existing, confirmed account")
    .fill(colleague);
  await page.getByLabel("Role").selectOption("BILLING_ADMIN");
  await page.getByLabel("Reason").fill("Runs billing");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);

  // Waiting, and not for whoever gave it to decide.
  const call = apiCaller(page);
  const employee = (
    await call(
      "GET",
      `/control-center/employees?q=${encodeURIComponent(colleague)}`,
    )
  ).items[0];
  await page.goto("/platform/roles");
  const table = page.getByRole("table", { name: "Privileged roles" });
  const person = page.locator(`a[href="/platform/employees/${employee.id}"]`);
  await expect(table.getByRole("row").filter({ has: person })).toContainText(
    "Waiting for approval",
  );
  const waiting = (
    await call("GET", "/control-center/roles/privileged-holders")
  ).find(
    (item: { employeeId: string; roleCode: string }) =>
      item.employeeId === employee.id && item.roleCode === "BILLING_ADMIN",
  );
  await apiCaller(other)(
    "POST",
    `/control-center/approvals/${waiting.waitingApprovalId}/decision`,
    {
      decision: "APPROVED",
      note: "Confirmed with Finance",
    },
  );

  await page.reload();
  const held = table.getByRole("row").filter({ has: person });
  await expect(held).toContainText("Ends in 90 days");
  await expect(
    held.getByRole("button", { name: /^Renew Finance for/ }),
  ).toBeVisible();
});
