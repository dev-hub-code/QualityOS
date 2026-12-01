import { execFileSync } from "node:child_process";
import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

const TEAMS: [team: string, role: string, start: RegExp, menu: string[], closed: string][] = [
  ["Support", "SUPPORT_ADMIN", /\/platform\/organisations$/, ["Organisations", "Subscriptions", "Trials", "Usage", "Announcements", "Support", "Email log"], "/platform/invoices"],
  ["Sales", "SALES", /\/platform\/organisations$/, ["Organisations", "Subscriptions", "Trials", "Usage", "Plans", "Features"], "/platform/payments"],
  ["Finance", "BILLING_ADMIN", /\/platform\/organisations$/, ["Organisations", "Subscriptions", "Trials", "Plans", "Invoices", "Payments", "Features", "Notifications"], "/platform/usage"],
  ["Security", "SECURITY_ADMIN", /\/platform\/operators$/, ["Operators", "Audit log"], "/platform/organisations"],
  ["Data analytics", "DATA_ANALYST", /\/platform\/dashboard$/, ["Dashboard", "Analytics"], "/platform/usage"],
];

for (const [team, role, start, menu, closed] of TEAMS) {
  test(`${team} sees its own pages, and every one of them works`, async ({ page }) => {
    test.setTimeout(60_000);
    const email = `team-${unique()}@example.com`;
    await signUp(page, email);
    makePlatformAdmin(email, true, false);
    execFileSync("docker", ["compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "qualityos", "-c",
      `UPDATE platform_admins SET role = '${role}' WHERE user_id = (SELECT id FROM users WHERE email = '${email}')`]);

    const refused: string[] = [];
    page.on("response", (reply) => {
      if (reply.url().includes("/api/v1/platform/") && reply.status() >= 400) refused.push(reply.url());
    });
    await page.goto("/start");
    await expect(page).toHaveURL(start);
    const links = page.getByRole("navigation", { name: "Control Center" }).getByRole("link");
    await expect(links.filter({ hasText: menu[0] }).first()).toBeVisible();
    const shown = (await links.allTextContents()).map((text) => text.trim());
    expect(shown.filter((label) => label !== "System health" && label !== "Back to workspace")).toEqual(menu);

    for (const label of menu) {
      await links.filter({ hasText: new RegExp(`^${label}$`) }).click();
      await page.waitForLoadState("networkidle");
      await expect(page.getByText("Your team does not have access")).toHaveCount(0);
    }
    expect(refused).toEqual([]);

    await page.goto(closed);
    await expect(page.getByText("Your team does not have access")).toBeVisible();
    expect(refused).toEqual([]);
  });
}
