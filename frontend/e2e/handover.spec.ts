import { expect, test } from "@playwright/test";
import { apiCaller, signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

test("a leaver's open work is handed over to someone else", async ({ page }) => {
  const id = unique();
  const email = `handover-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email);
  const call = apiCaller(page);

  const leaver = await call("POST", "/control-center/employees", {
    fullName: `Leaver ${id}`,
    email: `leaver-${id}@example.com`,
    status: "ACTIVE",
    joinedOn: "2026-01-05",
    reason: "Joined",
  });
  const task = await call("POST", "/control-center/tasks", {
    title: `Close the quarter ${id}`,
    assigneeIds: [leaver.id],
  });
  const me = (await call("GET", `/control-center/employees?q=${encodeURIComponent(email)}`)).items[0];

  await page.goto(`/platform/employees/${leaver.id}`);
  const tasks = page.getByRole("group", { name: "Tasks" });
  await expect(tasks.getByRole("link", { name: task.number })).toBeVisible();
  await tasks.getByRole("button", { name: "Hand over tasks" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("To", { exact: true }).selectOption(me.id);
  await dialog.getByLabel("Reason").fill("Leaving at the end of the month");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByText("Nothing open is theirs.")).toBeVisible();
});
