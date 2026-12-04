import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a sales manager adds a step within a stage, and a deal moves to it on the board", async ({ page }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `steps-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const step = `Legal ${id}`;

  await page.goto("/platform/sales-settings");
  const negotiation = page.getByRole("group", { name: "Steps of Negotiation" });
  await negotiation.getByRole("button", { name: "Add a step to Negotiation" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name", { exact: true }).fill(step);
  await dialog.getByLabel("Reason").fill("Contracts go through legal");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(negotiation.getByRole("listitem").filter({ hasText: step })).toBeVisible();

  const call = apiCaller(page);
  const deal = await call("POST", "/control-center/sales/opportunities", {
    name: `Rollout ${id}`,
    company: `Acme ${id}`,
    value: 120000,
  });
  await page.goto("/platform/sales");
  await page.getByRole("button", { name: "Board" }).click();
  const board = page.getByLabel("Board");
  await expect(board.getByRole("region", { name: "Prospecting" }).getByText(`Rollout ${id}`)).toBeVisible();
  await board.getByLabel(`Move ${deal.number}`).selectOption({ label: `Negotiation: ${step}` });
  await expect(board.getByRole("region", { name: `Negotiation: ${step}` }).getByText(`Rollout ${id}`)).toBeVisible();

  await page.goto(`/platform/sales/opportunities/${deal.id}`);
  await expect(page.getByLabel("Step")).toHaveValue(/.+/);
  await expect(page.getByLabel("Step").locator("option:checked")).toHaveText(step);

  // Tidy: the steps are shared. Switching it off moves the deal out; then nothing is at it, and it can go.
  const stages: { id: string; name: string; version: number }[] = await call(
    "GET",
    "/control-center/pipelines/OPPORTUNITY/stages",
  );
  const made = stages.find(({ name }) => name === step)!;
  const off = await call("PUT", `/control-center/pipelines/OPPORTUNITY/stages/${made.id}`, {
    version: made.version,
    name: step,
    active: false,
    reason: "Test over",
  });
  await call("DELETE", `/control-center/pipelines/OPPORTUNITY/stages/${made.id}?version=${off.version}&reason=Test%20over`);
});
