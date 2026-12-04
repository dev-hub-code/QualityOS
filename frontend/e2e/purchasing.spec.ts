import { expect, test } from "@playwright/test";
import { confirmAction, setSinglePersonReview, signUp } from "./helpers";
import { formatCalendarDay } from "../src/lib/dates";


test("a category can be added from the form when the list is empty", async ({ page }) => {
  await signUp(page);
  await page.getByRole("link", { name: "Suppliers" }).click();
  await page.getByRole("button", { name: "Add supplier", exact: true }).click();
  const category = page.getByLabel("Category", { exact: true });
  await expect(category.locator("option")).toHaveCount(1);

  await page.getByRole("button", { name: "Add category" }).click();
  await page.getByRole("textbox", { name: "New category name" }).fill("Raw material");
  await page.getByRole("textbox", { name: "New category name" }).press("Enter");

  await expect(category).toHaveValue(/.+/);
  await expect(category.locator("option:checked")).toHaveText("Raw material");
  await page.getByLabel("Code", { exact: true }).fill("SUP-CAT");
  await page.getByLabel("Name", { exact: true }).fill("Category Supplier");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toBeHidden();

  await page.getByRole("link", { name: "Products" }).click();
  await page.getByRole("button", { name: "Add product" }).click();
  await page.getByRole("button", { name: "Add category" }).click();
  await page.getByRole("textbox", { name: "New category name" }).fill("Forgings");
  await page.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByLabel("Category", { exact: true }).locator("option:checked")).toHaveText("Forgings");
});

test("categories are managed in one place, and one in use cannot be deleted", async ({ page }) => {
  await signUp(page);
  await page.getByRole("link", { name: "Categories" }).click();
  await expect(page).toHaveURL(/\/categories$/);
  const suppliers = page.getByRole("region", { name: "Supplier categories" });
  await expect(page.getByRole("region", { name: "Product categories" })).toBeVisible();
  await expect(page.getByRole("region", { name: "Defect categories" })).toBeVisible();

  await page.getByRole("button", { name: "Add supplier category" }).click();
  await page.getByRole("dialog").getByLabel("Name").fill("Forgings");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(suppliers.getByText("Forgings")).toBeVisible();

  await suppliers.getByRole("button", { name: "Rename" }).click();
  await page.getByRole("dialog").getByLabel("Name").fill("Castings");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(suppliers.getByText("Castings")).toBeVisible();

  await page.getByRole("link", { name: "Suppliers" }).click();
  await page.getByRole("button", { name: "Add supplier", exact: true }).click();
  await page.getByLabel("Code", { exact: true }).fill("SUP-USE");
  await page.getByLabel("Name", { exact: true }).fill("Used Category Supplier");
  await page.getByLabel("Category", { exact: true }).selectOption({ label: "Castings" });
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toBeHidden();

  await page.getByRole("link", { name: "Categories" }).click();
  await suppliers.getByRole("button", { name: "Delete" }).click();
  await confirmAction(page);
  await expect(page.getByText("This category is in use, so it cannot be deleted.")).toBeVisible();
  await expect(suppliers.getByText("Castings")).toBeVisible();
});

test("a supplier is approved, ordered from, and delivers in two batches", async ({ page }) => {
  await signUp(page);

  await page.getByRole("link", { name: "Facilities" }).click();
  await page.getByRole("button", { name: "Add facility" }).click();
  await page.getByLabel("Code", { exact: true }).fill("PUNE");
  await page.getByLabel("Name", { exact: true }).fill("Pune Plant");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("link", { name: "PUNE" })).toBeVisible();

  await page.getByRole("link", { name: "Materials" }).click();
  await page.getByRole("button", { name: "Add material" }).click();
  await page.getByLabel("Code", { exact: true }).fill("EN8");
  await page.getByLabel("Name", { exact: true }).fill("EN8 Bar");
  await page.getByLabel("Unit", { exact: true }).selectOption({ label: "KG – Kilogram" });
  await page.getByLabel("Shelf life in days, if lots expire").fill("180");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("link", { name: "EN8" })).toBeVisible();

  await page.getByRole("link", { name: "Suppliers" }).click();
  await page.getByRole("button", { name: "Add supplier", exact: true }).click();
  await page.getByLabel("Code", { exact: true }).fill("SUP-1");
  await page.getByLabel("Name", { exact: true }).fill("Bharat Steels");
  await page.getByRole("button", { name: "Save" }).click();
  await page.getByRole("link", { name: "SUP-1" }).click();
  await page.getByRole("button", { name: "Submit for approval" }).click();
  await confirmAction(page);
  // Approval is a second person's check, so whoever submitted it cannot approve it.
  await expect(page.getByText("You submitted this supplier, so someone else must approve it.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Approve" })).toHaveCount(0);
  // As the organisation's only member, they may once the organisation allows it, giving a reason.
  await setSinglePersonReview(page, true);
  await page.reload();
  await page.getByRole("button", { name: "Approve" }).click();
  const approval = page.getByRole("dialog", { name: "Approve your own supplier" });
  await approval.getByLabel("Why you are approving it yourself").fill("Only member of the organisation");
  await approval.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("button", { name: "Block" })).toBeVisible();
  await setSinglePersonReview(page, false);

  await page.getByLabel("Upload a document").setInputFiles({
    name: "iso-cert.pdf",
    mimeType: "application/pdf",
    buffer: Buffer.from("%PDF-1.7 certificate"),
  });
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "iso-cert.pdf" }).click();
  expect((await download).suggestedFilename()).toBe("iso-cert.pdf");

  await page.getByRole("link", { name: "Purchase orders" }).click();
  await page.getByRole("link", { name: "New purchase order" }).click();
  await page.getByLabel("Supplier", { exact: true }).selectOption({ label: "SUP-1 – Bharat Steels" });
  await page.getByLabel("Deliver to").selectOption({ label: "PUNE – Pune Plant" });
  await page.getByLabel("Material", { exact: true }).selectOption({ label: "EN8 – EN8 Bar" });
  await page.getByLabel("Quantity", { exact: true }).fill("100");
  await page.getByRole("button", { name: "Save draft" }).click();
  await page.getByRole("button", { name: "Issue" }).click();
  await confirmAction(page);

  await page.getByRole("link", { name: "Receive material" }).click();
  await page.getByRole("button", { name: "Add batch" }).click();
  await page.getByLabel("Supplier batch").nth(0).fill("HEAT-1");
  await page.getByLabel("Quantity received").nth(0).fill("90");
  await page.getByLabel("Supplier batch").nth(1).fill("HEAT-2");
  await page.getByLabel("Quantity received").nth(1).fill("20");
  await page.getByRole("button", { name: "Record receipt" }).click();
  await expect(page.getByText("Line 1, EN8: this receipt comes to 110 KG, but only 100 KG remains to be received.")).toBeVisible();

  await page.getByLabel("Quantity received").nth(1).fill("10");
  // The first lot takes its expiry from the material's shelf life; the second has one from the supplier.
  const receivedOn = await page.getByLabel("Received on").inputValue();
  const plusDays = (date: string, days: number) =>
    new Date(Date.parse(`${date}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);
  await page.getByLabel("Expiry date").nth(1).fill(plusDays(receivedOn, 30));
  await page.getByRole("button", { name: "Record receipt" }).click();
  await expect(page).toHaveURL(/material-receipts\//);
  await expect(page.getByText("HEAT-2")).toBeVisible();
  await expect(page.getByRole("row", { name: /HEAT-1/ }).getByText(formatCalendarDay(plusDays(receivedOn, 180)))).toBeVisible();
  await expect(page.getByRole("row", { name: /HEAT-2/ }).getByText(formatCalendarDay(plusDays(receivedOn, 30)))).toBeVisible();
  await expect(page.getByText("pending").first()).toBeVisible();

  await page.getByRole("link", { name: "View order" }).click();
  await expect(page.getByText("received", { exact: true }).first()).toBeVisible();
});
