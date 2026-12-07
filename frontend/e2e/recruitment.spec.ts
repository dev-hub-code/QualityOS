import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function rename(email: string, name: string) {
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c",
    `UPDATE control_center.employees SET full_name = '${name}' WHERE user_id = (SELECT id FROM users WHERE email = '${email}')`]);
}

/** A day and time in India two hours ago, as the dialog takes them. */
function twoHoursAgo() {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Kolkata", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
  }).formatToParts(new Date(Date.now() - 2 * 3_600_000));
  const part = (type: string) => parts.find((entry) => entry.type === type)!.value;
  return { day: `${part("year")}-${part("month")}-${part("day")}`, time: `${part("hour")}:${part("minute")}` };
}

test("an approved opening takes a candidate through an interview to a hire", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const id = unique();
  const managerEmail = `recruiting-${id}@example.com`;
  await signUp(page, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "RECRUITING_MANAGER");

  await page.goto("/platform/recruitment");
  await page.getByRole("button", { name: "Raise an opening" }).click();
  const raise = page.getByRole("dialog");
  await raise.getByLabel("Role").fill(`QA lead ${id}`);
  await raise.getByLabel("Department").selectOption({ index: 1 });
  await raise.getByLabel("Budget up to (₹ a year)").fill("1500000");
  await raise.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `QA lead ${id}` })).toBeVisible();
  await expect(page.getByText("Waiting for approval", { exact: true })).toBeVisible();
  const openingUrl = page.url();
  const approval = await page.getByRole("link", { name: "Open the approval" }).getAttribute("href");

  const hr = await (await browser.newContext()).newPage();
  const hrEmail = `hr-${id}@example.com`;
  await signUp(hr, hrEmail);
  makePlatformAdmin(hrEmail, true, true, "HR_MANAGER");
  await hr.goto(approval!);
  await hr.getByRole("button", { name: "Approve" }).click();
  await hr.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(hr.getByRole("button", { name: "Approve" })).toHaveCount(0);

  const interviewerEmail = `interviewer-${id}@example.com`;
  const interviewer = await (await browser.newContext()).newPage();
  await signUp(interviewer, interviewerEmail);
  makePlatformAdmin(interviewerEmail, true, true, "SUPPORT_ENGINEER");
  rename(interviewerEmail, `Interviewer ${id}`);

  await page.goto(openingUrl);
  await page.getByRole("button", { name: "Add candidate" }).click();
  const add = page.getByRole("dialog");
  await add.getByLabel("Name").fill(`Nisha Kulkarni ${id}`);
  await add.getByLabel("Email").fill(`nisha-${id}@example.com`);
  await add.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `Nisha Kulkarni ${id}` })).toBeVisible();
  const candidateUrl = page.url();

  const { day, time } = twoHoursAgo();
  await page.getByRole("button", { name: "Schedule interview" }).click();
  const schedule = page.getByRole("dialog");
  await schedule.getByLabel("Round").fill("Technical");
  await schedule.getByLabel("Day").fill(day);
  await schedule.getByLabel("Time (India)").fill(time);
  await schedule.getByLabel("Interviewer", { exact: true }).selectOption({ label: `Interviewer ${id}` });
  await schedule.getByRole("button", { name: "Save" }).click();
  await expect(schedule).toHaveCount(0);
  await expect(page.getByRole("list", { name: "Technical panel" })).toContainText("No scorecard yet");

  await interviewer.goto("/platform/interviews");
  await interviewer.getByRole("link", { name: new RegExp(`Technical: Nisha Kulkarni ${id}`) }).click();
  await expect(interviewer.getByRole("list", { name: "Offers" })).toHaveCount(0);
  await interviewer.getByRole("button", { name: "Give my scorecard" }).click();
  const card = interviewer.getByRole("dialog");
  await card.getByLabel("Rating (1 to 5)").fill("5");
  await card.getByLabel("Recommendation").selectOption({ label: "Strong hire" });
  await card.getByLabel("Notes").fill("Excellent on test design");
  await card.getByRole("button", { name: "Save" }).click();
  await expect(interviewer.getByRole("list", { name: "Technical panel" })).toContainText("5 of 5, Strong hire");

  await page.goto(candidateUrl);
  await expect(page.getByRole("list", { name: "Technical panel" })).toContainText("Excellent on test design");
  await page.getByRole("button", { name: "Make an offer" }).click();
  await page.getByRole("dialog").getByLabel("Pay a year (₹)").fill("1400000");
  await page.getByRole("dialog").getByLabel("Joins on").fill(new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Kolkata" }).format(new Date()));
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Approved: ready to give")).toBeVisible();
  await page.getByRole("button", { name: "Accepted" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Hired", { exact: true }).first()).toBeVisible();

  await page.goto(openingUrl);
  await expect(page.getByText("Filled", { exact: true })).toBeVisible();
});
