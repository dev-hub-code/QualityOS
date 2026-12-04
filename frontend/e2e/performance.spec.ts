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
