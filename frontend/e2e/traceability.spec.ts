import { expect, test } from "@playwright/test";
import { apiCaller, PASSWORD, signUp, unique, confirmAction } from "./helpers";
import { acceptInvitation, inviteUser } from "./mail";
import { dispatchedBatch, prepare, publishTemplate, step } from "./trace-setup";

test("raw material is traced through production and inspection to the customer", async ({ page, browser }) => {
  test.setTimeout(90_000);
  await signUp(page);
  await prepare(page);
  const managerEmail = `manager-${unique()}@example.com`;
  await inviteUser(page, managerEmail, "Quality Manager");
  const manager = await acceptInvitation(browser, managerEmail, "Meera Iyer", PASSWORD);

  await page.goto("/production-batches");
  await step(page, "Start batch", async (dialog) => {
    await dialog.getByLabel("Product").selectOption({ label: "SHAFT – Drive Shaft" });
    await dialog.getByLabel("Facility").selectOption({ label: "PUNE – Pune Plant" });
    await dialog.getByLabel("Planned quantity").fill("10");
  });
  await expect(page).toHaveURL(/production-batches\/.+/);
  const batchUrl = page.url();

  await step(page, "Record material used", async (dialog) => {
    await dialog.getByLabel("Lot or batch").selectOption({ index: 1 });
    await dialog.getByLabel("Quantity used").fill("20");
  });
  await expect(page.getByText("EN8 – EN8 Bar")).toBeVisible();
  // Quantities carry their unit.
  await expect(page.getByText("20 PCS", { exact: true })).toBeVisible();
  await expect(page.getByText("10 PCS", { exact: true })).toBeVisible();
  await step(page, "Complete batch", (dialog) => dialog.getByLabel("Produced quantity").fill("10"));
  await step(page, "Add serial numbers", (dialog) =>
    dialog.getByLabel("Serial numbers (one per line)").fill("SN-1\nSN-2"),
  );
  await expect(page.getByText("SN-1, SN-2")).toBeVisible();

  await page.getByRole("button", { name: "Inspect" }).click();
  // The only published final template is chosen already.
  await expect(page.getByLabel("Template").locator("option:checked")).toHaveText("FINAL – Final check");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page).toHaveURL(/inspections\//);
  await page.getByLabel("DIA sample 1").fill("20.0");
  await page.getByRole("button", { name: "Submit for approval" }).click();
  await confirmAction(page);
  await expect(page.getByText("submitted", { exact: true }).first()).toBeVisible();

  await manager.goto(page.url());
  await manager.getByRole("button", { name: "Approve" }).click();
  await manager.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await step(manager, "Record disposition", (dialog) =>
    dialog.getByLabel("Disposition", { exact: true }).selectOption("ACCEPT"),
  );

  await page.goto(batchUrl);
  await expect(page.getByText("released", { exact: true }).first()).toBeVisible();

  // Released stock can take an outgoing check before it ships.
  await publishTemplate(page, "OUT", "Outgoing check", "OQC");
  await page.reload();
  await page.getByRole("button", { name: "Inspect" }).click();
  await expect(page.getByRole("dialog").getByText(/^OQC inspection of PB-/)).toBeVisible();
  await expect(page.getByLabel("Template").locator("option:checked")).toHaveText("OUT – Outgoing check");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page).toHaveURL(/inspections\//);
  await page.getByLabel("DIA sample 1").fill("20.0");
  await page.getByRole("button", { name: "Submit for approval" }).click();
  await confirmAction(page);
  await manager.goto(page.url());
  await manager.getByRole("button", { name: "Approve" }).click();
  await manager.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await step(manager, "Record disposition", (dialog) =>
    dialog.getByLabel("Disposition", { exact: true }).selectOption("ACCEPT"),
  );
  await page.goto(batchUrl);
  await expect(page.getByText("released", { exact: true }).first()).toBeVisible();

  await page.goto("/dispatches");
  await step(page, "Record dispatch", async (dialog) => {
    await dialog.getByLabel("Customer").selectOption({ label: "TATA – Tata Motors" });
    await dialog.getByLabel("Date").fill(new Date().toISOString().slice(0, 10));
    await dialog.getByRole("button", { name: "Add another batch" }).click();
    await dialog.getByLabel("Released batch 1").selectOption({ index: 1 });
    await dialog.getByLabel("Quantity 1").fill("2");
    await dialog.getByLabel("Serial numbers 1, if tracked (one per line)").fill("SN-1\nSN-2");
    await dialog.getByLabel("Released batch 2").selectOption({ index: 1 });
    await dialog.getByLabel("Quantity 2").fill("3");
  });
  await expect(page.getByText("Tata Motors")).toBeVisible();

  // Starting from the supplier's heat number, the trace reaches the customer.
  await page.goto("/traceability");
  await page.getByLabel("Batch, serial, receipt, material or product").fill("HEAT-7");
  await page.getByRole("button", { name: "Search" }).click();
  await page.getByText("Supplier batch HEAT-7", { exact: false }).locator("..").getByRole("link").click();
  await expect(page.getByText("Customers who received this:")).toBeVisible();
  await expect(page.getByText("Tata Motors").first()).toBeVisible();
  await expect(page.getByRole("link", { name: /^PB-/ }).first()).toBeVisible();

  // And from a serial number, it reaches back to the supplier.
  await page.goto("/traceability");
  await page.getByLabel("Batch, serial, receipt, material or product").fill("SN-1");
  await page.getByRole("button", { name: "Search" }).click();
  await expect(page.getByText("Serial number SN-1")).toBeVisible();
  await page.getByRole("link", { name: "SN-1", exact: true }).click();
  await page.getByRole("link", { name: /^PB-/ }).click();
  await expect(page.getByText("Bharat Steels", { exact: false }).first()).toBeVisible();
  await expect(page.getByText("supplier batch HEAT-7", { exact: false }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: /Inspection|FQC inspection/ }).first()).toBeVisible();

  // A dispatch recorded by mistake is reversed. It stays on the trace, and the customer no longer counts as affected.
  const traceUrl = page.url();
  // The dispatch and its customer each have a page of their own.
  await page.goto("/dispatches");
  await page.getByRole("link", { name: /^DSP-/ }).first().click();
  await expect(page.getByRole("heading", { name: /^DSP-/ })).toBeVisible();
  await expect(page.getByText("Nothing has come back.")).toBeVisible();
  await page.getByRole("link", { name: "Tata Motors" }).click();
  await expect(page.getByRole("heading", { name: "Tata Motors" })).toBeVisible();
  await expect(page.getByRole("link", { name: /^DSP-/ })).toHaveCount(1);
  await page.goto("/dispatches");
  await step(page, "Reverse", (dialog) => dialog.getByLabel("Why this dispatch never really happened").fill("Wrong customer"));
  await expect(page.getByText("reversed", { exact: true })).toBeVisible();
  await page.goto(traceUrl);
  await expect(page.getByText("reversed: Wrong customer", { exact: false }).first()).toBeVisible();
  await expect(page.getByText("Customers who received this:")).toHaveCount(0);
});

test("a wrong lot on a completed batch is corrected with approval", async ({ page, browser }) => {
  test.setTimeout(90_000);
  await signUp(page);
  await prepare(page);
  const call = apiCaller(page);
  const lots: { itemId: string }[] = await call("GET", "/material-receipts/released-lots");
  const products: { items: { id: string }[] } = await call("GET", "/products");
  const facilities: { items: { id: string }[] } = await call("GET", "/facilities");
  const created = await call("POST", "/production-batches", {
    productId: products.items[0].id,
    facilityId: facilities.items[0].id,
    plannedQuantity: "5",
  });
  await call("POST", `/production-batches/${created.batch.id}/consume`, { receiptItemId: lots[0].itemId, quantity: "5" });
  await call("POST", `/production-batches/${created.batch.id}/complete`, { producedQuantity: "5" });
  // The lot is counted in pieces. The correction is entered in dozens and converted.
  await call("POST", "/units", { code: "DOZ", name: "Dozen", dimension: "Count", toBase: "12" });
  const managerEmail = `manager-${unique()}@example.com`;
  await inviteUser(page, managerEmail, "Quality Manager");
  const manager = await acceptInvitation(browser, managerEmail, "Meera Iyer", PASSWORD);

  await page.goto(`/production-batches/${created.batch.id}`);
  await page.getByRole("button", { name: "Request correction" }).click();
  await page.getByRole("dialog").getByLabel("Quantity actually used").fill("0.5");
  await page.getByRole("dialog").getByLabel("Unit, if not that lot's or batch's own").selectOption({ label: "DOZ – Dozen" });
  await page.getByRole("dialog").getByLabel("Why this entry is wrong").fill("Weighed twice");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page).toHaveURL(/material-corrections\/.+/);
  await page.getByRole("button", { name: "Submit for approval" }).click();
  await confirmAction(page);
  await expect(page.getByText("Someone other than you must approve this.")).toBeVisible();
  await expect(page.getByText("6 PCS (entered as 0.5 DOZ)")).toBeVisible();

  await manager.goto(page.url());
  await step(manager, "Approve", (dialog) => dialog.getByLabel("Note").fill("Checked the scale log"));
  await expect(manager.getByText("applied", { exact: true }).first()).toBeVisible();

  await page.goto(`/production-batches/${created.batch.id}`);
  await expect(page.getByText("Reversed: Weighed twice")).toBeVisible();
});

test("returned goods stay out of stock until an inspection accepts them", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const { batchId, manager } = await dispatchedBatch(page, browser);

  await page.goto("/dispatches");
  await expect(page.getByRole("button", { name: "Record return" })).toHaveCount(0);
  await step(page, "Confirm shipment", (dialog) =>
    dialog.getByLabel("Shipped on").fill(new Date().toISOString().slice(0, 10)),
  );
  await expect(page.getByRole("button", { name: "Reverse", exact: true })).toHaveCount(0);
  await step(page, "Record return", async (dialog) => {
    await dialog.getByLabel(/^Returned from .* \(up to 10 PCS\)$/).fill("4");
    await dialog.getByLabel("Return reference").fill("RMA-1");
    await dialog.getByLabel("Date received").fill(new Date().toISOString().slice(0, 10));
    await dialog.getByLabel("Reason for return").fill("Scratched in transit");
    await dialog.getByLabel("Something was wrong with the goods: raise an NCR").check();
  });
  await expect(page.getByText("(4 PCS returned)")).toBeVisible();
  await expect(page.getByRole("button", { name: "Reverse", exact: true })).toHaveCount(0);

  await page.goto(`/production-batches/${batchId}`);
  await expect(page.getByText("Available", { exact: true }).locator("..")).toContainText("0");

  // The complaint raised an NCR, which leads back to the return.
  await page.goto("/dispatch-reversals");
  await page.getByRole("link", { name: /^RET-/ }).click();
  await expect(page).toHaveURL(/dispatch-reversals\/[0-9a-f-]+$/);
  const returnUrl = page.url();
  await page.getByRole("link", { name: /^NCR-/ }).click();
  await expect(page.getByText(/Customer return RET-.* from Tata Motors/).first()).toBeVisible();
  await page.getByRole("link", { name: "Customer return", exact: true }).click();
  await expect(page).toHaveURL(returnUrl);
  await page.getByRole("button", { name: "Inspect" }).click();
  await page.getByLabel("Template").selectOption({ label: "FINAL – Final check" });
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page).toHaveURL(/inspections\//);
  const returnInspection = page.url();
  await page.getByLabel("DIA sample 1").fill("20.0");
  await page.getByRole("button", { name: "Submit for approval" }).click();
  await confirmAction(page);
  await expect(page.getByText("submitted", { exact: true }).first()).toBeVisible();

  await manager.goto(returnInspection);
  await manager.getByRole("button", { name: "Approve" }).click();
  await manager.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await step(manager, "Record disposition", (dialog) =>
    dialog.getByLabel("Disposition", { exact: true }).selectOption("ACCEPT"),
  );

  await page.goto(`/production-batches/${batchId}`);
  await expect(page.getByText("Available", { exact: true }).locator("..")).toContainText("4");
});

test("an expected return waits for the goods, and the recall report shows what is still out", async ({
  page,
  browser,
}) => {
  test.setTimeout(90_000);
  const { batchNumber } = await dispatchedBatch(page, browser);
  const today = new Date().toISOString().slice(0, 10);
  const report = `/traceability/${encodeURIComponent(batchNumber)}`;

  await page.goto(report);
  await expect(page.getByText("Shipment not confirmed for:")).toBeVisible();

  await page.goto("/dispatches");
  await expect(page.getByText("awaiting shipment", { exact: false }).first()).toBeVisible();
  await step(page, "Confirm shipment", (dialog) => dialog.getByLabel("Shipped on").fill(today));
  await step(page, "Record return", async (dialog) => {
    await dialog.getByLabel(/^Returned from /).fill("3");
    await dialog.getByLabel("Return reference").fill("RMA-EXPECTED");
    await dialog.getByLabel("Date received or expected").fill(today);
    await dialog.getByLabel("Reason for return").fill("Wrong size");
    await dialog.getByLabel("Not here yet: the goods are on their way").click();
  });

  await page.goto("/dispatch-reversals");
  await page.getByRole("link", { name: /^RET-/ }).click();
  await expect(page.getByRole("button", { name: "Inspect" })).toHaveCount(0);
  await step(page, "Mark received", (dialog) => dialog.getByLabel("Date received").fill(today));
  await expect(page.getByRole("button", { name: "Inspect" })).toBeVisible();

  await page.goto(report);
  await page.getByRole("link", { name: "Recall report" }).click();
  await expect(page.getByRole("heading", { name: `Recall report: ${batchNumber}` })).toBeVisible();
  const row = page.getByRole("row").nth(1);
  await expect(row.getByRole("cell").nth(4)).toHaveText("3 PCS");
  await expect(row.getByRole("cell").nth(5)).toHaveText("7 PCS");
});

test("one return takes goods back from several lines of a dispatch", async ({ page, browser }) => {
  test.setTimeout(90_000);
  await dispatchedBatch(page, browser, [], true);
  const today = new Date().toISOString().slice(0, 10);

  await page.goto("/dispatches");
  await step(page, "Confirm shipment", (dialog) => dialog.getByLabel("Shipped on").fill(today));
  await page.getByRole("button", { name: "Record return" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Return reference").fill("RMA-BOTH");
  await dialog.getByLabel("Date received or expected").fill(today);
  await dialog.getByLabel("Reason for return").fill("Customer cancelled part of the order");

  // Nothing to return yet: the form says so rather than sending an empty return.
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Enter the quantity returned from at least one batch.")).toBeVisible();

  await dialog.getByLabel(/^Returned from .*, line 1 \(up to 5 PCS\)$/).fill("2");
  await dialog.getByLabel(/^Returned from .*, line 2 \(up to 5 PCS\)$/).fill("3");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("(2 PCS returned)")).toBeVisible();
  await expect(page.getByText("(3 PCS returned)")).toBeVisible();

  await page.goto("/dispatch-reversals");
  await expect(page.getByRole("link", { name: /^RET-/ })).toHaveCount(1);
});

test("global search finds dispatches by customer and recalls by reason", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const { batchNumber } = await dispatchedBatch(page, browser);
  const call = apiCaller(page);
  await call("POST", "/recalls", {
    batchNumbers: [batchNumber],
    recallDate: new Date().toISOString().slice(0, 10),
    reason: "Hairline cracks in the shaft",
    instructions: "Stop use and return all units",
  });
  const card = (title: string) =>
    page.locator("[data-slot='card']").filter({ has: page.getByText(title, { exact: true }) });
  const search = async (term: string) => {
    await page.getByLabel("Search everything").fill(term);
    await page.getByLabel("Search everything").press("Enter");
  };

  await page.goto("/dashboard");
  await search("tata motors");
  await expect(card("Dispatches")).toContainText("Tata Motors, dispatched");
  await expect(card("Recalls")).toContainText("Nothing matches.");

  await search("hairline");
  await expect(card("Recalls")).toContainText("Hairline cracks in the shaft");
  await card("Recalls").getByRole("link").first().click();
  await expect(page).toHaveURL(/\/recalls\/[0-9a-f-]+$/);

  await page.goto("/recalls");
  await page.getByLabel("Search recalls").fill("no such recall");
  await expect(page.getByText("No recalls.")).toBeVisible();
});

test("a customer's complaint with nothing sent back raises an NCR on the dispatch", async ({ page, browser }) => {
  test.setTimeout(90_000);
  await dispatchedBatch(page, browser);
  const today = new Date().toISOString().slice(0, 10);

  await page.goto("/dispatches");
  await step(page, "Confirm shipment", (dialog) => dialog.getByLabel("Shipped on").fill(today));
  await page.getByRole("link", { name: /^DSP-/ }).first().click();
  await expect(page.getByText("No complaints about this dispatch.")).toBeVisible();
  await step(page, "Record complaint", async (dialog) => {
    await dialog.getByLabel("Complaint reference, such as a call or email").fill("CALL-17");
    await dialog.getByLabel("Received on").fill(today);
    await dialog.getByLabel("Severity").selectOption("CRITICAL");
    await dialog.getByLabel("What the customer reported").fill("Shafts snapped on the assembly line");
  });
  const dispatchUrl = page.url();
  await page.getByRole("link", { name: /^NCR-/ }).click();
  await expect(page.getByText(/Customer complaint from Tata Motors about DSP-/).first()).toBeVisible();
  await expect(page.getByText("Shafts snapped on the assembly line", { exact: false }).first()).toBeVisible();
  await page.getByRole("link", { name: "Customer complaint", exact: true }).click();
  await expect(page).toHaveURL(dispatchUrl);
});
