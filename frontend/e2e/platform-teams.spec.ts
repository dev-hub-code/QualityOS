import { expect, test } from "@playwright/test";
import { signUp, unique } from "./helpers";
import { makePlatformAdmin } from "./operators";

const TEAMS: [team: string, role: string, start: RegExp, menu: string[], closed: string][] = [
  ["Support", "SUPPORT_MANAGER", /\/platform\/overview$/, ["Overview", "My work", "Tasks", "Approvals", "Escalations", "My leave", "Attendance", "My interviews", "Organisations", "Subscriptions", "Customer health", "Trials", "Usage", "Datasets", "Announcements", "Support", "Knowledge base", "Support settings", "Email log", "Performance", "Incidents"], "/platform/invoices"],
  ["Sales", "SALES_MANAGER", /\/platform\/overview$/, ["Overview", "My work", "Tasks", "Approvals", "Escalations", "My leave", "Attendance", "My interviews", "Organisations", "Subscriptions", "Customer health", "Trials", "Usage", "Pipeline", "Leads", "Promotion codes", "Sales settings", "Plans", "Datasets", "Features", "Performance", "Incidents"], "/platform/payments"],
  ["Finance", "BILLING_ADMIN", /\/platform\/overview$/, ["Overview", "My work", "Tasks", "Approvals", "Escalations", "My leave", "Attendance", "My interviews", "Organisations", "Subscriptions", "Customer health", "Trials", "Promotion codes", "Plans", "Invoices", "Payments", "Datasets", "Features", "Notifications", "Incidents"], "/platform/usage"],
  ["Security", "SECURITY_MANAGER", /\/platform\/overview$/, ["Overview", "My work", "Tasks", "Approvals", "Escalations", "My leave", "Attendance", "My interviews", "Performance", "Incidents", "Vulnerabilities", "Sign-ins", "Access reviews", "Operators", "Roles", "Audit log", "Control Center audit"], "/platform/organisations"],
  ["Data analytics", "SENIOR_DATA_SCIENTIST", /\/platform\/overview$/, ["Overview", "Dashboard", "My work", "Tasks", "Approvals", "Escalations", "My leave", "Attendance", "My interviews", "Analytics", "Reports", "Segments", "Report schedules", "Datasets", "Incidents"], "/platform/usage"],
];

for (const [team, role, start, menu, closed] of TEAMS) {
  test(`${team} sees its own pages, and every one of them works`, async ({ page }) => {
    test.setTimeout(60_000);
    const email = `team-${unique()}@example.com`;
    await signUp(page, email);
    makePlatformAdmin(email, true, false, role);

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
