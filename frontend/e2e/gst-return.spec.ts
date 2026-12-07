import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("an owner without a GSTIN gives their state, and Finance downloads a month's GSTR-1 files", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const customer = await (await browser.newContext()).newPage();
  await signUp(customer, `owner-${unique()}@example.com`);

  await customer.goto("/settings");
  // A GSTIN's own state would have to agree; this organisation has none.
  await customer.getByLabel("GSTIN").fill("");
  await customer.getByLabel("State").selectOption({ label: "Karnataka" });
  const saved = customer.waitForResponse(
    (response) =>
      response.request().method() === "PUT" &&
      response.url().includes("/api/v1/organizations/"),
  );
  await customer.getByRole("button", { name: "Save changes" }).click();
  expect((await saved).status()).toBe(200);
  await customer.reload();
  await expect(customer.getByLabel("State")).toHaveValue("29");

  const rootEmail = `root-${unique()}@example.com`;
  await signUp(page, rootEmail);
  makePlatformAdmin(rootEmail);
  await page.goto("/platform/invoices");
  const month = await page.evaluate(() => {
    const now = new Date();
    return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
  });
  await page.getByLabel("GST return for").fill(month);
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "Download GSTR-1 files" }).click();
  expect((await download).suggestedFilename()).toBe(`gstr1-${month}.zip`);

  // Only Finance's people may.
  const refused = await customer.request.get(
    `/api/v1/platform/invoices/gst-return?month=${month}`,
  );
  expect(refused.status()).toBe(403);
});
