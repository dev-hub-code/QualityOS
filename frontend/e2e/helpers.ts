import { expect, type Page } from "@playwright/test";
import { linkFromEmail } from "./mail";

export const PASSWORD = "correct-horse-battery";
export const unique = () => `${Date.now()}-${Math.floor(Math.random() * 1e6)}`;

/** Registers, confirms the email address and signs in, which leaves the page on onboarding. */
export async function registerOwner(page: Page, email: string, organization = `Acme ${unique()}`) {
  await page.goto("/register");
  await page.getByLabel("Organisation name").fill(organization);
  await page.getByLabel("Your name").fill("Asha Rao");
  await page.getByLabel("Work email").fill(email);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Create organisation" }).click();
  await expect(page.getByRole("heading", { name: "Check your inbox" })).toBeVisible();
  await page.goto(await linkFromEmail(email, "/verify-email"));
  await page.getByRole("button", { name: "Confirm email" }).click();
  await page.getByRole("link", { name: "Continue" }).click();
  await expect(page).toHaveURL(/login/);
  await page.getByLabel("Email").locator("visible=true").fill(email);
  await page.getByLabel("Password").locator("visible=true").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).locator("visible=true").click();
  await expect(page).toHaveURL(/onboarding/);
}

export async function finishOnboarding(page: Page) {
  await page.getByLabel("GSTIN").fill("27AAPFU0939F1ZV");
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page).toHaveURL(/dashboard/);
}

export async function signUp(page: Page, email = `owner-${unique()}@example.com`) {
  await registerOwner(page, email);
  await finishOnboarding(page);
}

/** Calls the API through the app's proxy, as the signed-in user. */
/**
 * Calls the API as the signed-in user and returns the response's data. A refused call is printed, so a test that
 * fails later shows why its setup went wrong.
 */
export function apiCaller(page: Page) {
  return async (method: string, path: string, data: unknown = {}) => {
    const { status, body } = await page.evaluate(
      async ([method, path, data]) => {
        const init =
          method === "GET"
            ? {}
            : { method, headers: { "content-type": "application/json" }, body: JSON.stringify(data) };
        const response = await fetch(`/api/v1${path}`, init);
        return { status: response.status, body: await response.json().catch(() => null) };
      },
      [method, path, data] as const,
    );
    if (status >= 400) console.warn(`${method} ${path} -> ${status} ${JSON.stringify(body?.error ?? body)}`);
    return body?.data;
  };
}

/** Answers yes to the confirmation an important action asks for: its confirm button is the last in the dialog. */
export async function confirmAction(page: Page) {
  const question = page.getByRole("alertdialog");
  await question.getByRole("button").last().click();
  await expect(question).toBeHidden();
}

interface ReviewSettings {
  singlePersonReview: boolean;
  capaRequiredFrom: string;
  effectivenessRequiredFrom: string;
  actionEvidenceRequired: boolean;
  capaEscalationDays: number;
  version: number | null;
}

/** Lets the sole member of an organisation review their own work, with a reason each time, or stops it. */
export async function setSinglePersonReview(page: Page, on: boolean) {
  const call = apiCaller(page);
  const current: ReviewSettings = await call("GET", "/organizations/current/settings");
  const saved: ReviewSettings | undefined = await call("PUT", "/organizations/current/settings", {
    singlePersonReview: on,
    capaRequiredFrom: current.capaRequiredFrom,
    effectivenessRequiredFrom: current.effectivenessRequiredFrom,
    actionEvidenceRequired: current.actionEvidenceRequired,
    capaEscalationDays: current.capaEscalationDays,
    version: current.version,
  });
  expect(saved?.singlePersonReview, "single-person review setting saved").toBe(on);
}

/**
 * Approves a submitted supplier while its organisation has a single member. Approval needs someone other than whoever
 * submitted it, so the sole member approves it as a recorded self-review: the setting is switched on for this step, a
 * reason is given, and the setting is switched off again so the rest of the test runs under the default rules.
 */
export async function approveSupplierAlone(page: Page, supplierId: string) {
  const call = apiCaller(page);
  await setSinglePersonReview(page, true);
  const approved: { status: string } | undefined = await call("POST", `/suppliers/${supplierId}/approve`, {
    note: "Sole member of the organisation",
  });
  expect(approved?.status, "supplier approved").toBe("APPROVED");
  await setSinglePersonReview(page, false);
}

/**
 * A day as the server counts it, in India, as YYYY-MM-DD: now by default, or a moment given in milliseconds. The UTC
 * date is a day behind from midnight to 05:30 in India, so a date made with toISOString starts an order "yesterday".
 */
export function indiaDate(at: number = Date.now()): string {
  return new Date(at).toLocaleDateString("en-CA", { timeZone: "Asia/Kolkata" });
}
