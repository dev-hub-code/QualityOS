import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ConfirmProvider } from "@/components/ui/confirm-dialog";
import { api } from "@/lib/api";
import { payWithRazorpay } from "@/lib/razorpay-checkout";
import BillingPage from "./page";

vi.mock("@/lib/api", async (real) => ({
  ...(await real<typeof import("@/lib/api")>()),
  api: { get: vi.fn(), post: vi.fn() },
}));
vi.mock("@/lib/razorpay-checkout", () => ({ payWithRazorpay: vi.fn() }));
vi.mock("@/hooks/use-me", () => ({ useMe: () => ({ data: { permissions: ["SUBSCRIPTION_MANAGE"] } }) }));

const invoice = (number: string) => ({
  id: number, invoiceNumber: number, planName: "Growth", total: 1180, amount: 1000, status: "ISSUED",
  issuedOn: "2026-12-01", dueOn: "2026-12-08", prorationCredit: null, renewal: false, extraDays: 0,
});
let cancelledAt: string | null;
let paymentInReview: boolean;
let invoices: ReturnType<typeof invoice>[];
let posted: string[];
let answer: (path: string) => unknown;

beforeEach(() => {
  cancelledAt = null;
  paymentInReview = false;
  invoices = [invoice("BILL-1")];
  posted = [];
  answer = (path) => (path.endsWith("/checkout") ? { orderId: "QOS-1" } : { status: "ACTIVE" });
  vi.mocked(payWithRazorpay).mockReset().mockResolvedValue("paid");
  vi.mocked(api.get).mockImplementation(async (path: string) => {
    if (path === "/subscription") {
      return { planCode: "GROWTH", planName: "Growth", state: "ACTIVE", endsAt: "2026-12-30T00:00:00Z", cancelledAt,
        users: 1, maxUsers: 5, facilities: 1, maxFacilities: 1, storageBytes: 0, maxStorageMb: null,
        inspectionsThisMonth: 0, maxMonthlyInspections: null, attachments: 0, maxAttachments: null };
    }
    if (path.endsWith("/payment-gateway")) return { available: true, mode: "sandbox", paymentInReview };
    if (path.endsWith("/invoices")) return invoices;
    if (path.endsWith("/credit-notes")) {
      return [{ id: "n", creditNoteNumber: "CN-1", issuedOn: "2026-12-01", total: 118, invoiceNumber: "BILL-0",
        reason: "Goodwill", refund: null }];
    }
    return [];
  });
  vi.mocked(api.post).mockImplementation(async (path: string) => {
    posted.push(path);
    return answer(path);
  });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ConfirmProvider><BillingPage /></ConfirmProvider>
    </QueryClientProvider>,
  );
});

const payButton = () => screen.queryByRole("button", { name: /^Pay ₹/ });
const pay = async () => fireEvent.click(await screen.findByRole("button", { name: /^Pay ₹/ }));

describe("billing page", () => {
  it("takes the pay button away while a payment it was told of has not arrived, and checks it again", async () => {
    await pay();
    const check = await screen.findByRole("button", { name: "Check payment again" });
    expect(payButton()).toBeNull();
    answer = () => ({ status: "ABANDONED" });
    fireEvent.click(check);
    await screen.findByText(/no money was taken/);
    expect(payButton()).not.toBeNull();
    expect(posted.filter((path) => path.endsWith("/checkout"))).toHaveLength(1);
    expect(posted.at(-1)).toBe("/subscription/gateway-orders/QOS-1/confirm");
  });

  it("takes it away when what happened to a payment could not be asked", async () => {
    answer = (path) => {
      if (path.endsWith("/checkout")) return { orderId: "QOS-1" };
      throw new Error("Razorpay could not be reached.");
    };
    await pay();
    await screen.findByText("Razorpay could not be reached.");
    expect(payButton()).toBeNull();
    expect(screen.getByRole("button", { name: "Check payment again" })).toBeTruthy();
  });

  it("keeps it when checkout was closed without paying", async () => {
    vi.mocked(payWithRazorpay).mockResolvedValue("closed");
    await pay();
    await waitFor(() => expect(posted).toHaveLength(2));
    await waitFor(() => expect(payButton()?.textContent).toMatch(/^Pay ₹/));
    expect(screen.queryByRole("button", { name: "Check payment again" })).toBeNull();
  });

  it("takes it away while money that could not be applied is looked at", async () => {
    answer = (path) => {
      if (path.endsWith("/checkout")) return { orderId: "QOS-1" };
      paymentInReview = true;
      return { status: "NEEDS_REVIEW" };
    };
    await pay();
    await screen.findByText(/could not be applied to an invoice/);
    expect(payButton()).toBeNull();
    expect(screen.queryByRole("button", { name: "Check payment again" })).toBeNull();
  });

  it("offers no check of an awaited payment once money is being looked at", async () => {
    answer = (path) => {
      paymentInReview = !path.endsWith("/checkout");
      return path.endsWith("/checkout") ? { orderId: "QOS-1" } : { status: "ACTIVE" };
    };
    await pay();
    await screen.findByText(/could not be applied to an invoice/);
    expect(screen.queryByRole("button", { name: "Check payment again" })).toBeNull();
  });

  it("shows the invoice that replaced the one it was asked to pay, and says so", async () => {
    answer = () => {
      invoices = [invoice("BILL-2")];
      throw new Error("a new invoice has replaced it");
    };
    await pay();
    await screen.findByText(/Invoice BILL-2 for/);
    expect(screen.getByRole("alert").textContent).toContain("a new invoice has replaced it");
    expect(screen.queryByText(/Invoice BILL-1 for/)).toBeNull();
  });

  it("lets the next invoice be paid though a payment of another is awaited", async () => {
    await pay();
    await screen.findByRole("button", { name: "Check payment again" });
    invoices = [invoice("BILL-2")];
    fireEvent.click(screen.getByRole("button", { name: "Check payment again" }));
    await screen.findByText(/Invoice BILL-2 for/);
    expect(payButton()).not.toBeNull();
  });

  it("says what becomes of an open invoice when cancelling, and after", async () => {
    fireEvent.click(await screen.findByRole("button", { name: "Cancel subscription" }));
    await screen.findByText(/Invoice BILL-1 stays open, but you do not need to pay it/);
    answer = () => {
      cancelledAt = "2026-12-01T00:00:00Z";
      return {};
    };
    fireEvent.click(screen.getAllByRole("button", { name: "Cancel subscription", hidden: true }).at(-1)!);
    await screen.findByText(/You cancelled, so you do not need to pay it/);
  });

  it("names every PDF link", async () => {
    await screen.findByRole("link", { name: "PDF of invoice BILL-1" });
    await screen.findByRole("link", { name: "PDF of credit note CN-1" });
    expect(screen.getByRole("columnheader", { name: "Download" })).toBeTruthy();
  });
});
