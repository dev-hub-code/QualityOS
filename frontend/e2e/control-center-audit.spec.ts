import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("the Control Center audit log is searched and exported with a reason", async ({
  page,
}) => {
  const email = `auditor-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const code = `AUD_${unique()}`
    .toUpperCase()
    .replace(/[^A-Z0-9_]/g, "_")
    .slice(0, 30);
  await apiCaller(page)("POST", "/control-center/roles", {
    code,
    name: `Role ${code}`,
    permissions: ["PLATFORM_SUPPORT_VIEW"],
    reason: "Made to be found",
  });

  await page.goto("/platform/control-center-audit");
  await expect(
    page.getByRole("heading", { name: "Control Center audit" }),
  ).toBeVisible();
  await page.getByLabel("Who").fill(email);
  await page.getByLabel("Action").fill("role_created");
  const entries = page.getByRole("table", { name: "Audit entries" });
  await expect(entries.getByRole("row")).toHaveCount(2);
  await expect(entries).toContainText("ROLE_CREATED");
  await entries.getByRole("button", { name: "View" }).click();
  await expect(page.getByRole("dialog")).toContainText("Made to be found");
  await page.keyboard.press("Escape");

  await page.getByRole("button", { name: "Export CSV" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toContainText("action ROLE_CREATED");
  await dialog.getByLabel("Reason").fill("Quarterly review");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  const exported = page
    .getByRole("table", { name: "Exports" })
    .getByRole("row")
    .filter({ hasText: email });
  await expect(exported).toContainText("1 entry");
  const download = page.waitForEvent("download");
  await exported
    .getByRole("link", { name: /^Download control-center-audit-/ })
    .click();
  expect((await download).suggestedFilename()).toMatch(
    /^control-center-audit-\d{4}-\d{2}-\d{2}\.csv$/,
  );
});
