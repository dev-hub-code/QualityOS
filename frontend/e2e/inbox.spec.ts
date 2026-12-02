import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function rename(email: string, name: string) {
  execFileSync("docker", [
    "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c",
    `UPDATE control_center.employees SET full_name = '${name}' WHERE user_id = (SELECT id FROM users WHERE email = '${email}')`,
  ]);
}

test("a task given to someone rings their Control Center bell and opens from it", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const id = unique();
  const giverEmail = `give-${id}@example.com`;
  const givenEmail = `given-${id}@example.com`;
  const given = await (await browser.newContext()).newPage();
  await signUp(page, giverEmail);
  makePlatformAdmin(giverEmail);
  await signUp(given, givenEmail);
  makePlatformAdmin(givenEmail, true, true, "SUPPORT_ENGINEER");
  rename(givenEmail, `Meera ${id}`);

  // They choose not to be emailed about tasks given to them; it still shows in the app.
  await given.goto("/platform/inbox");
  await given.getByRole("button", { name: "Mark all read" }).click();
  await expect(given.getByRole("link", { name: "Control Center notifications", exact: true })).toBeVisible();
  const emailed = given.getByRole("checkbox", { name: /A task is given to me/ });
  await expect(emailed).toBeChecked();
  await emailed.click();
  await expect(emailed).not.toBeChecked();

  await page.goto("/platform/tasks");
  await page.getByRole("button", { name: "New task" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Title").fill(`Renew the certificate ${id}`);
  await dialog.getByPlaceholder("Find people by name").fill(`Meera ${id}`);
  await dialog.getByLabel(`Meera ${id}`).click();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(page).toHaveURL(/\/platform\/tasks\/[0-9a-f-]{36}$/);

  await given.reload();
  await expect(given.getByRole("link", { name: "Control Center notifications, 1 unread" }).first()).toBeVisible();
  const notice = given.getByRole("list", { name: "Notifications" }).getByRole("button").filter({ hasText: "was given to you" });
  await expect(notice).toContainText(`Renew the certificate ${id}`);
  await notice.click();
  await expect(given.getByRole("heading", { name: `Renew the certificate ${id}` })).toBeVisible();
  await expect(given.getByRole("link", { name: "Control Center notifications", exact: true }).first()).toBeVisible();
});
