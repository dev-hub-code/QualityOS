import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("an owner downloads all their data; closing waits for a second Super Admin and can be undone", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `owner-${unique()}@example.com`);
  const me = await apiCaller(customer)("GET", "/auth/me");

  // The owner's own copy, from Settings.
  await customer.goto("/settings/organisation");
  const ownDownload = customer.waitForEvent("download");
  await customer
    .getByRole("button", { name: "Download all your data" })
    .click();
  expect((await ownDownload).suggestedFilename()).toBe("qualityos-export.zip");

  const rootEmail = `root-${unique()}@example.com`;
  await signUp(page, rootEmail);
  makePlatformAdmin(rootEmail);
  const other = await (await browser.newContext()).newPage();
  const otherEmail = `root-${unique()}@example.com`;
  await signUp(other, otherEmail);
  makePlatformAdmin(otherEmail);

  const organisation = `/platform/organisations/${me.tenantId}`;
  await page.goto(organisation);
  const exported = page.waitForEvent("download");
  await page.getByRole("button", { name: "Export data" }).click();
  await page.getByLabel("Reason").fill("Customer asked for a copy");
  await page.getByRole("button", { name: "Save" }).click();
  expect((await exported).suggestedFilename()).toBe(
    `organisation-${me.tenantId}.zip`,
  );

  await page.getByRole("button", { name: "Close organisation" }).click();
  await page.getByLabel("Reason").fill("Contract ended");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  const held = page.getByRole("list", { name: "Held for approval" });
  await expect(held).toContainText("Waiting for approval");
  await expect(held).toContainText("and erase its data 90 days later");

  const waiting = (
    await apiCaller(page)(
      "GET",
      `/platform/held-actions?tenantId=${me.tenantId}`,
    )
  )[0];
  await apiCaller(other)(
    "POST",
    `/control-center/approvals/${waiting.approvalId}/decision`,
    {
      decision: "APPROVED",
      note: "Confirmed with the customer",
    },
  );
  await page.reload();
  await expect(
    page.getByRole("alert").filter({ hasText: "Closed on" }),
  ).toContainText("erased in 90 days");

  await page.getByRole("button", { name: "Reopen" }).click();
  await page.getByLabel("Reason").fill("Closed by mistake");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(
    page.getByRole("button", { name: "Close organisation" }),
  ).toBeVisible();
});
