import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a department's performance reads month by month, with its own measures", async ({
  page,
}) => {
  const email = `performance-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.goto("/platform/performance");
  await expect(
    page.getByRole("heading", { name: "Department performance" }),
  ).toBeVisible();
  await page
    .getByLabel("Department or team")
    .selectOption({ label: "Support Management" });
  const common = page.getByRole("table", { name: "Work and decisions" });
  await expect(
    common.getByRole("row", { name: /^Tasks finished Tasks moved/ }),
  ).toBeVisible();
  await expect(
    common.getByRole("columnheader", { name: /so far/ }),
  ).toBeVisible();
  await expect(common.getByRole("columnheader")).toHaveCount(8);
  const own = page.getByRole("table", { name: "Support Management's own" });
  await expect(
    own.getByRole("row", { name: /First responses on time/ }),
  ).toBeVisible();

  await page.getByRole("button", { name: "12 months" }).click();
  await expect(common.getByRole("columnheader")).toHaveCount(14);
});

test("someone outside a department sets its target, and the month reads against it", async ({
  page,
}) => {
  const email = `targets-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);

  await page.goto("/platform/performance");
  await page
    .getByLabel("Department or team")
    .selectOption({ label: "Security Management" });
  const targets = page.getByRole("table", { name: "Targets" });
  await targets
    .getByRole("button", { name: "Set target for Tasks overdue at month end" })
    .click();
  const dialog = page.getByRole("dialog");
  await dialog
    .getByLabel("Target", { exact: true })
    .selectOption({ label: "At most" });
  await dialog.getByLabel("Figure", { exact: true }).fill("1000");
  await dialog.getByLabel("Reason").fill("Keep overdue work in hand");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(
    targets.getByRole("row", { name: /Tasks overdue at month end/ }),
  ).toContainText("at most 1,000");
  await expect(
    page
      .getByRole("table", { name: "Work and decisions" })
      .getByRole("row", { name: /^Tasks overdue at month end/ }),
  ).toContainText("✓ met so far, at most 1,000");
});
