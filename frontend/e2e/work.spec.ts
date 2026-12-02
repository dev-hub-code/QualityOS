import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

/** Every test account is called the same; this gives one operator a name of their own to be found by. */
function rename(email: string, name: string) {
  execFileSync("docker", [
    "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c",
    `UPDATE control_center.employees SET full_name = '${name}' WHERE user_id = (SELECT id FROM users WHERE email = '${email}')`,
  ]);
}

test("two people changing one task: one is told, and nothing is lost", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const id = unique();
  const firstEmail = `work-a-${id}@example.com`;
  const secondEmail = `work-b-${id}@example.com`;
  const second = await (await browser.newContext()).newPage();
  await signUp(page, firstEmail);
  makePlatformAdmin(firstEmail);
  await signUp(second, secondEmail);
  makePlatformAdmin(secondEmail, true, true, "SUPPORT_ENGINEER");
  rename(secondEmail, `Ravi ${id}`);

  // The first starts a task and gives it to the second.
  await page.goto("/platform/tasks");
  await page.getByRole("button", { name: "New task" }).click();
  let dialog = page.getByRole("dialog");
  await dialog.getByLabel("Title").fill(`Check the backups ${id}`);
  await dialog.getByLabel("Priority").selectOption({ label: "High" });
  await dialog.getByPlaceholder("Find people by name").fill(`Ravi ${id}`);
  await dialog.getByLabel(`Ravi ${id}`).click();
  await expect(dialog.getByRole("button", { name: `Remove Ravi ${id}` })).toBeVisible();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(page).toHaveURL(/\/platform\/tasks\/[0-9a-f-]{36}$/);
  await expect(page.getByRole("heading", { name: `Check the backups ${id}` })).toBeVisible();

  // The second finds it in their own work, with no permission to see anyone else's.
  await second.goto("/platform/workspace");
  await second.getByRole("link", { name: `Check the backups ${id}` }).click();
  await expect(second.getByRole("heading", { name: `Check the backups ${id}` })).toBeVisible();

  // Both open the change form; the first saves first.
  await page.getByRole("button", { name: "Change" }).click();
  await second.getByRole("button", { name: "Change" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Title").fill(`Check last night's backups ${id}`);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);

  // The second is told, and what they typed is still there.
  const theirs = second.getByRole("dialog");
  await theirs.getByLabel("Priority").selectOption({ label: "Urgent" });
  await theirs.getByRole("button", { name: "Save" }).click();
  await expect(theirs.getByText(/Someone else changed this/)).toBeVisible();
  await expect(theirs.getByLabel("Priority")).toHaveValue("URGENT");

  // Having reloaded, they see the first's change and make theirs on top of it.
  await second.reload();
  await expect(second.getByRole("heading", { name: `Check last night's backups ${id}` })).toBeVisible();
  await second.getByRole("button", { name: "Change" }).click();
  await second.getByRole("dialog").getByLabel("Priority").selectOption({ label: "Urgent" });
  await second.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(second.getByRole("dialog")).toHaveCount(0);

  // They work on it: a move, a comment and a file.
  await second.getByRole("group", { name: "Move to" }).getByRole("button", { name: "In progress" }).click();
  await second.getByRole("dialog").getByLabel("Note (optional)").fill("Starting now");
  await second.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(second.getByRole("dialog")).toHaveCount(0);
  await second.getByLabel("Add a comment").fill("Last night's run finished cleanly");
  await second.getByRole("button", { name: "Comment" }).click();
  await expect(second.getByRole("list", { name: "Comments" })).toContainText("Last night's run finished cleanly");
  await second.getByLabel("Add a file").setInputFiles({
    name: "backup-log.pdf",
    mimeType: "application/pdf",
    buffer: Buffer.from("%PDF-1.7\nBackup log\n"),
  });
  await expect(second.getByRole("link", { name: "backup-log.pdf" })).toBeVisible();

  // The first sees all of it, both people's changes kept, and the whole history.
  await page.reload();
  await expect(page.getByText("Urgent", { exact: true })).toBeVisible();
  await expect(page.getByRole("list", { name: "Comments" })).toContainText("Last night's run finished cleanly");
  const history = page.getByRole("list", { name: "History" }).getByRole("listitem");
  await expect(history).toHaveCount(6);
  await expect(history.nth(0)).toContainText("Added backup-log.pdf");
  await expect(history.nth(1)).toContainText("Commented");
  await expect(history.nth(2)).toContainText("Moved from To do to In progress");
  await expect(history.nth(3)).toContainText("Priority: High → Urgent");
  await expect(history.nth(4)).toContainText(`Title: Check the backups ${id} → Check last night's backups ${id}`);
  await expect(history.nth(5)).toContainText("Started the task");
});

test("workflows are changed by whoever may manage them", async ({ page }) => {
  test.setTimeout(90_000);
  const id = unique();
  const email = `flow-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  await page.goto("/platform/workflows");
  await page.getByRole("button", { name: "New workflow" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Code", { exact: true }).fill(`W${id}`.toUpperCase().replace(/[^A-Z0-9_]/g, "_"));
  await dialog.getByLabel("Name", { exact: true }).fill(`Review ${id}`);
  await dialog.getByRole("button", { name: "Add a state" }).click();
  await dialog.getByLabel("State 3 code").fill("REVIEW");
  await dialog.getByLabel("State 3 name").fill("In review");
  await dialog.getByRole("group", { name: "State 1" }).getByLabel("In review").check();
  await dialog.getByRole("group", { name: "State 3" }).getByLabel("Done").check();
  await dialog.getByLabel("Reason").fill("Reviews need their own steps");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByText(`Review ${id}`, { exact: true })).toBeVisible();
  const card = page.locator('[data-slot="card"]').filter({ has: page.getByRole("button", { name: `Change Review ${id}` }) });
  await expect(card.getByRole("listitem").filter({ hasText: /In review\s*→ Done/ })).toBeVisible();
});
