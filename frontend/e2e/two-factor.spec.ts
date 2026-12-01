import { expect, test, type Page } from "@playwright/test";
import { PASSWORD, signUp, unique } from "./helpers";
import { acceptInvitation, inviteUser } from "./mail";
import { fromBase32, totp } from "./second-factor";

/** Turns it on in My account. Returns the recovery codes. */
async function turnOn(page: Page): Promise<string[]> {
  await page.goto("/settings");
  await page.getByLabel("Your password").fill(PASSWORD);
  await page.getByRole("button", { name: "Show the code to scan" }).click();
  const key = (await page.getByTestId("second-factor-secret").textContent()) ?? "";
  await page.getByLabel("Six-digit code from the app").fill(totp(fromBase32(key)));
  await page.getByRole("button", { name: "Confirm" }).click();
  const list = page.getByRole("list", { name: "Recovery codes" }).getByRole("listitem");
  await expect(list).toHaveCount(10);
  const codes = await list.allTextContents();
  await page.getByRole("button", { name: "I have saved them" }).click();
  await expect(page.getByText("10 recovery codes left.")).toBeVisible();
  return codes;
}

async function signIn(page: Page, email: string) {
  await page.context().clearCookies();
  await page.goto("/login");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
}

test("a member turns it on, signs in with a recovery code, and turns it off", async ({ page }) => {
  const email = `owner-${unique()}@example.com`;
  await signUp(page, email);
  const codes = await turnOn(page);

  await signIn(page, email);
  await expect(page.getByRole("heading", { name: "Enter your authenticator code" })).toBeVisible();
  await page.goto("/dashboard");
  await expect(page).toHaveURL(/\/login/);

  await signIn(page, email);
  await page.getByRole("button", { name: /Use a recovery code/ }).click();
  await page.getByLabel("Recovery code").fill(codes[0].toLowerCase());
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page).toHaveURL(/\/dashboard$/);

  await page.goto("/settings");
  await expect(page.getByText("9 recovery codes left.")).toBeVisible();
  await page.getByRole("button", { name: "Turn off two-factor" }).click();
  await page.getByLabel("Your password").fill(PASSWORD);
  await page.getByLabel(/Code from the app/).fill(codes[0]);
  await page.getByRole("button", { name: "Turn off" }).click();
  await expect(page.getByRole("alert").filter({ hasText: "already used" })).toBeVisible();
  await page.getByLabel(/Code from the app/).fill(codes[1]);
  await page.getByRole("button", { name: "Turn off" }).click();
  await expect(page.getByText(/^Off\. This is optional/)).toBeVisible();
  await signIn(page, email);
  await expect(page).toHaveURL(/\/dashboard$/);
});

test("an administrator resets a member of their organisation who lost their phone", async ({ page, browser }) => {
  test.setTimeout(60_000);
  await signUp(page);
  const email = `member-${unique()}@example.com`;
  await inviteUser(page, email, "Viewer");
  const member = await acceptInvitation(browser, email, "Meera Iyer", PASSWORD);
  await turnOn(member);

  await page.goto("/users");
  const row = page.getByRole("row", { name: email });
  await row.getByRole("button", { name: "Reset two-factor" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Your password").fill("not the password");
  await dialog.getByRole("button", { name: "Reset" }).click();
  await expect(dialog.getByRole("alert")).toContainText("password is not right");
  await dialog.getByLabel("Your password").fill(PASSWORD);
  await dialog.getByRole("button", { name: "Reset" }).click();
  await expect(dialog).toBeHidden();
  await expect(row.getByRole("button", { name: "Reset two-factor" })).toHaveCount(0);
  await signIn(member, email);
  await expect(member).toHaveURL(/\/dashboard$/);
});
