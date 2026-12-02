import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

function sql(statement: string) {
  execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c", statement]);
}

test("anyone reports an incident, and security takes it on", async ({ page, browser }) => {
  test.setTimeout(90_000);
  const id = unique();
  const email = `reporter-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SUPPORT_ENGINEER");

  await page.goto("/platform/security/incidents");
  await page.getByRole("button", { name: "Report an incident" }).click();
  const report = page.getByRole("dialog");
  await report.getByLabel("What happened, in a line").fill(`Phishing email ${id}`);
  await report.getByLabel("Kind").selectOption({ label: "Phishing" });
  await report.getByLabel("How bad").selectOption({ label: "Sev 2: major" });
  await report.getByLabel(/^Details/).fill("Asked me to sign in on a look-alike page. I did not.");
  await report.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `Phishing email ${id}` })).toBeVisible();
  const incidentUrl = page.url();
  await expect(page.getByRole("button", { name: "Change" })).toHaveCount(0);

  const security = await (await browser.newContext()).newPage();
  const securityEmail = `sec-engineer-${id}@example.com`;
  await signUp(security, securityEmail);
  makePlatformAdmin(securityEmail, true, true, "SECURITY_ENGINEER");
  await security.goto("/platform/security/incidents");
  await security.getByRole("link", { name: new RegExp(`Phishing email ${id}`) }).click();
  await security.getByRole("button", { name: "Take it" }).click();
  await expect(security.getByRole("button", { name: "Take it" })).toHaveCount(0);
  await security.getByRole("button", { name: "Change" }).click();
  await security.getByRole("dialog").getByLabel("Status").selectOption({ label: "Investigating" });
  await security.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(security.getByRole("list", { name: "Timeline" })).toContainText("Open to Investigating");

  await page.goto(incidentUrl);
  await expect(page.getByText("Investigating", { exact: true }).first()).toBeVisible();
  await page.getByRole("button", { name: "Add note" }).click();
  await page.getByRole("dialog").getByLabel("Note").fill("Forwarded the email to security.");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("list", { name: "Timeline" })).toContainText("Forwarded the email to security.");
});

test("accepting a vulnerability's risk waits for the security manager", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const id = unique();
  const email = `vuln-engineer-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SECURITY_ENGINEER");

  await page.goto("/platform/security/vulnerabilities");
  await expect(page.getByRole("list", { name: "Deadlines" })).toContainText("7 days");
  await page.getByRole("button", { name: "Record vulnerability" }).click();
  const record = page.getByRole("dialog");
  await record.getByLabel("Title").fill(`Old jQuery ${id}`);
  await record.getByLabel("Severity").selectOption({ label: "Low" });
  await record.getByLabel("What is affected").fill("marketing site");
  await record.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `Old jQuery ${id}` })).toBeVisible();

  await page.getByRole("button", { name: "Accept the risk" }).click();
  const risk = page.getByRole("dialog");
  const until = new Date(Date.now() + 30 * 86_400_000).toISOString().slice(0, 10);
  await risk.getByLabel("Until").fill(until);
  await risk.getByLabel("Why it is safe to wait").fill("No user input reaches it; replaced next sprint.");
  await risk.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Risk exception waiting for approval", { exact: false })).toBeVisible();
  const approval = await page.getByRole("link", { name: "Follow the approval" }).getAttribute("href");
  const vulnerabilityUrl = page.url();

  const manager = await (await browser.newContext()).newPage();
  const managerEmail = `sec-manager-${id}@example.com`;
  await signUp(manager, managerEmail);
  makePlatformAdmin(managerEmail, true, true, "SECURITY_MANAGER");
  await manager.goto(approval!);
  await manager.getByRole("button", { name: "Approve" }).click();
  await manager.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(manager.getByRole("button", { name: "Approve" })).toHaveCount(0);

  await page.goto(vulnerabilityUrl);
  await expect(page.getByText("Risk accepted", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Accept the risk" })).toHaveCount(0);
});

test("an access review is decided by others, and revoking ends the role", async ({ page, browser }) => {
  test.setTimeout(120_000);
  sql("UPDATE control_center.access_reviews SET status = 'CLOSED', closed_at = now() WHERE status = 'OPEN'");
  const id = unique();
  const email = `review-manager-${id}@example.com`;
  await signUp(page, email);
  makePlatformAdmin(email, true, true, "SECURITY_MANAGER");
  const engineer = await (await browser.newContext()).newPage();
  const engineerEmail = `review-engineer-${id}@example.com`;
  await signUp(engineer, engineerEmail);
  makePlatformAdmin(engineerEmail, true, true, "SECURITY_ENGINEER");
  const name = `Engineer ${id}`;
  const ownName = `Manager ${id}`;
  for (const [who, called] of [[engineerEmail, name], [email, ownName]]) {
    sql(`UPDATE control_center.employees SET full_name = '${called}' WHERE user_id = (SELECT id FROM users WHERE email = '${who}')`);
  }

  await page.goto("/platform/access-reviews");
  await page.getByRole("button", { name: "Start a review" }).click();
  await page.getByRole("dialog").getByLabel("Name").fill(`Review ${id}`);
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `Review ${id}` })).toBeVisible();

  await expect(page.getByRole("row", { name: new RegExp(ownName) })).toHaveCount(1);
  await expect(page.getByRole("button", { name: new RegExp(`Keep .* for ${ownName}`) })).toHaveCount(0);

  await page.getByRole("button", { name: new RegExp(`Revoke Security Engineer from ${name}`) }).click();
  await page.getByRole("dialog").getByLabel("Why it is no longer needed").fill("Moved to support");
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.getByRole("tab", { name: "All" }).click();
  await expect(page.getByRole("row", { name: new RegExp(name) })).toContainText("Revoked");

  await engineer.goto("/platform/security/vulnerabilities");
  await expect(engineer.getByText("Your team does not have access")).toBeVisible();
});
