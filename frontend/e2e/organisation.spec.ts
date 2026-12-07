import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a person is added, moved and invited, and their whole history reads back", async ({ page }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `org-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  await page.goto("/platform/departments");

  for (const name of [`First ${id}`, `Second ${id}`]) {
    await page.getByRole("button", { name: "Add department" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel("Code").fill(`D${name.startsWith("First") ? "A" : "B"}${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_"));
    await dialog.getByLabel("Name").fill(name);
    await dialog.getByLabel("Reason").fill("New department");
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByText(name)).toBeVisible();
  }

  await page.goto("/platform/teams");
  await page.getByRole("button", { name: "Add team" }).click();
  let dialog = page.getByRole("dialog");
  await dialog.getByLabel("Department").selectOption({ label: `Second ${id}` });
  await dialog.getByLabel("Name").fill(`Team ${id}`);
  await dialog.getByLabel("Reason").fill("New team");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText(`Team ${id}`)).toBeVisible();

  await page.goto("/platform/employees");
  await page.getByRole("button", { name: "Add employee" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name").fill(`Person ${id}`);
  await dialog.getByLabel("Work email").fill(`person-${id}@example.com`);
  await dialog.getByLabel("Designation").fill("Engineer");
  await dialog.getByLabel("Department and team").selectOption({ label: `First ${id}` });
  await dialog.getByLabel("Reason").fill("Hired");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);

  await page.getByLabel("Search employees").fill(`Person ${id}`);
  await page.getByRole("link", { name: `Person ${id}` }).click();
  await page.getByRole("button", { name: "Change", exact: true }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Department and team").selectOption({ label: `Second ${id}: Team ${id}` });
  await dialog.getByLabel("Reason").fill("Reorganised");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  const lines = page.getByRole("list", { name: "History" }).getByRole("listitem");
  await expect(lines).toHaveCount(2);
  await expect(lines.nth(0)).toContainText("Transferred on");
  await expect(lines.nth(0)).toContainText(`Department: First ${id} → Second ${id}`);
  await expect(lines.nth(0)).toContainText("Reorganised");
  await expect(lines.nth(1)).toContainText("Joined on");

  await page.getByRole("button", { name: "Invite" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Role").selectOption({ label: "Recruiter" });
  await dialog.getByLabel("Reaches").selectOption({ label: "Own department" });
  await dialog.getByLabel("Reason").fill("Joining");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("This role cannot be limited that way")).toBeVisible();
  await dialog.getByLabel("Reaches").selectOption({ label: "Whole organisation" });
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await page.goto("/platform/operators");
  await page.getByLabel("Name or email").fill(`person-${id}@example.com`);
  await expect(page.getByRole("row", { name: `person-${id}@example.com` })).toBeVisible();

  await page.goto("/platform/hierarchy");
  await expect(page.getByRole("link", { name: `Person ${id}` })).toBeVisible();
  // The figure leads to exactly the people it counts.
  await page.goto("/platform/teams");
  await page.getByRole("row", { name: new RegExp(`Team ${id}`) }).getByRole("link", { name: "1" }).click();
  await expect(page.getByRole("link", { name: /^Person / })).toHaveCount(1);
  await expect(page.getByLabel("Department or team")).toHaveValue(/\|.+/);
});

test("the organisation pages are only for those who may read them", async ({ page }) => {
  const email = `org-sales-${unique()}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, false, "SALES_MANAGER");
  for (const path of ["departments", "teams", "employees", "hierarchy"]) {
    await page.goto(`/platform/${path}`);
    await expect(page.getByText("Your team does not have access")).toBeVisible();
  }
  await expect(page.getByRole("navigation", { name: "Control Center" }).getByRole("link", { name: "Employees" })).toHaveCount(0);
});
