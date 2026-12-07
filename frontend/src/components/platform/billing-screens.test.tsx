import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import OrganisationsPage from "@/app/(app)/platform/organisations/page";
import InvoicesPage from "@/app/(app)/platform/invoices/page";
import { CreditNoteDialog, CreditNotes } from "@/components/billing/credit-notes";
import { ConfirmProvider } from "@/components/ui/confirm-dialog";
import { api } from "@/lib/api";
import { recordSchema } from "@/lib/record-form";
import { EXTEND_FIELDS, previewText, RaiseInvoiceDialog } from "./billing-dialogs";
import { UnappliedPayments } from "./unapplied-payments";

vi.mock("@/lib/api", async (real) => ({
  ...(await real<typeof import("@/lib/api")>()),
  api: { get: vi.fn(), post: vi.fn() },
}));
let permissions: string[];
vi.mock("@/hooks/use-me", () => ({ usePermission: (name: string) => permissions.includes(name) }));

let answers: Record<string, unknown>;
const posted = () => vi.mocked(api.post).mock.calls;
const preview = {
  listPrice: 9000, credit: 5998.99, creditNote: "Unused time on BILL-1", extraDays: 0, amount: 3001.01,
  taxAmount: 540.18, total: 3541.19, replaces: null as string | null,
};
const payment = {
  tenantId: "t", organisation: "Acme", orderId: "o", gatewayOrderId: "QOS-1", invoiceNumber: "BILL-1", amount: 1000,
  currency: "INR", since: "2026-12-01T00:00:00Z", status: "NEEDS_REVIEW", reason: "The payment must match",
  paidByHand: null as string | null, refundStatus: null, refundFailure: null,
};
const show = (page: ReactNode) =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ConfirmProvider>{page}</ConfirmProvider>
    </QueryClientProvider>,
  );

beforeEach(() => {
  permissions = ["PLATFORM_BILLING_MANAGE", "PLATFORM_INVOICE_MANAGE"];
  vi.mocked(api.post).mockReset().mockResolvedValue({});
  answers = {
    "/platform/plans": [{ id: "p", name: "Professional" }],
    "/platform/unapplied-payments": [payment],
    "/platform/organisations/t/invoices/i/creditable": 0.03,
    "/platform/organisations/t/invoice-preview": preview,
  };
  vi.mocked(api.get).mockImplementation(async (path: string) => answers[path.split("?")[0]]);
});

describe("payments waiting for review", () => {
  it("shows what came in and why, and refunds it by bank or gateway", async () => {
    show(<UnappliedPayments />);
    await screen.findByText(/₹1,000.00 on order QOS-1/);
    expect(screen.getByText("Why: The payment must match")).toBeTruthy();
    expect(screen.queryByText(/recorded by hand/)).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Refund" }));
    await screen.findByText(/Refund ₹1,000.00 on order QOS-1/);
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Wrong amount" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]).toEqual([
      "/platform/organisations/t/gateway-orders/o/refund",
      { refundBy: "GATEWAY", reference: null, refundedOn: null, reason: "Wrong amount" },
    ]);
  });

  it("warns of a payment recorded by hand, and never guesses an amount or a currency", async () => {
    answers["/platform/unapplied-payments"] = [
      { ...payment, paidByHand: "HAND-1" },
      { ...payment, orderId: "o2", amount: null },
      { ...payment, orderId: "o3", currency: "USD" },
    ];
    show(<UnappliedPayments />);
    await screen.findByText(/HAND-1/);
    expect(screen.getByText(/an amount Razorpay has not told us/)).toBeTruthy();
    expect(screen.getByText(/1000.00 USD/)).toBeTruthy();
  });
});

describe("raising an invoice", () => {
  const fill = async () => {
    show(<RaiseInvoiceDialog tenantId="t" onClose={() => {}} />);
    await screen.findByRole("option", { name: "Professional" });
    fireEvent.change(screen.getByLabelText("Plan"), { target: { value: "p" } });
    fireEvent.change(screen.getByLabelText("Billing period"), { target: { value: "MONTHLY" } });
    fireEvent.change(screen.getByLabelText(/Amount before GST/), { target: { value: "9000" } });
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Agreed" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await screen.findByText("Raise an invoice for ₹3,541.19?");
  };

  it("asks first, showing the credit that comes off", async () => {
    await fill();
    expect(screen.getByText(/₹5,998.99 credit for unused time on BILL-1 comes off it/)).toBeTruthy();
    expect(vi.mocked(api.get).mock.calls.map(([path]) => path)).toContain(
      "/platform/organisations/t/invoice-preview?planId=p&cycle=MONTHLY&amount=9000",
    );
    expect(posted()).toHaveLength(0);
    fireEvent.click(screen.getByRole("button", { name: "Raise invoice" }));
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0][0]).toBe("/platform/organisations/t/invoices");
  });

  it("raises nothing when the answer is no", async () => {
    await fill();
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    await screen.findByText(/was not raised/);
    expect(posted()).toHaveLength(0);
  });

  it("says what else happens", () => {
    expect(previewText({ ...preview, credit: 0 })).not.toContain("credit");
    expect(previewText({ ...preview, replaces: "BILL-9" })).toContain("It replaces BILL-9.");
    const covered = previewText({ ...preview, total: 0, extraDays: 12 });
    expect(covered).toContain("adds 12 days");
    expect(covered).toContain("the plan changes at once");
  });
});

describe("credit notes", () => {
  it("offers what is left, not the whole invoice", async () => {
    show(
      <CreditNoteDialog
        path="/platform/organisations/t"
        invoice={{ id: "i", invoiceNumber: "BILL-1", amount: 5999 } as never}
        onClose={() => {}}
      />,
    );
    const amount = await screen.findByLabelText("Amount before GST (up to ₹0.03)");
    expect((amount as HTMLInputElement).value).toBe("0.03");
  });

  const failed = {
    id: "n", creditNoteNumber: "CN-1", issuedOn: "2026-12-01", total: 118, invoiceNumber: "BILL-1", reason: "Goodwill",
    refund: { id: "r", status: "FAILED", provider: "RAZORPAY", failureReason: "Not enough balance" },
  };

  it("lets a failed refund be made again, by an operator only", async () => {
    answers["/platform/organisations/t/credit-notes"] = [failed];
    answers["/subscription/credit-notes"] = [failed];
    const own = show(<CreditNotes path="/subscription" />);
    await screen.findByText("Refund failed");
    expect(screen.queryByRole("button", { name: "Refund again" })).toBeNull();
    own.unmount();
    show(<CreditNotes path="/platform/organisations/t" canRefresh />);
    fireEvent.click(await screen.findByRole("button", { name: "Refund again" }));
    fireEvent.change(await screen.findByLabelText("Reason"), { target: { value: "Again" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(posted()[0]?.[0]).toBe("/platform/organisations/t/refunds/r/retry"));
  });

  it("offers no second refund while the first is not known to have failed", async () => {
    answers["/platform/organisations/t/credit-notes"] = [{ ...failed, refund: { ...failed.refund, status: "PENDING" } }];
    show(<CreditNotes path="/platform/organisations/t" canRefresh />);
    await screen.findByText("Refund in progress");
    expect(screen.queryByRole("button", { name: "Refund again" })).toBeNull();
  });
});

describe("what each operator sees", () => {
  beforeEach(() => {
    answers["/platform/organisations"] = {
      total: 1,
      items: [{ tenantId: "t", organizationName: "Acme", openInvoices: [], suspendedAt: null,
        subscription: { planName: "Growth", state: "ACTIVE", endsAt: "2026-12-30T00:00:00Z" } }],
    };
    answers["/platform/invoices"] = { total: 1, items: [{ id: "i", tenantId: "t", organisation: "Acme",
      invoiceNumber: "BILL-1", total: 1, paid: 0, outstanding: 1, dueOn: "2026-12-08", status: "ISSUED" }] };
  });

  it.each([
    [["PLATFORM_BILLING_MANAGE", "PLATFORM_INVOICE_MANAGE"], 1, 1],
    [["PLATFORM_INVOICE_MANAGE"], 0, 1],
    [["PLATFORM_TRIAL_MANAGE"], 0, 0],
    [["PLATFORM_CUSTOMER_MANAGE"], 1, 0],
    [[], 0, 0],
  ])("%s", async (held, extend, raise) => {
    permissions = held;
    show(<OrganisationsPage />);
    await screen.findByText("Acme");
    expect(screen.queryAllByRole("button", { name: "Extend" })).toHaveLength(extend);
    expect(screen.queryAllByRole("button", { name: "Raise invoice" })).toHaveLength(raise);
    expect(screen.getByRole("columnheader", { name: "Actions" })).toBeTruthy();
  });

  it("names every column of the invoices", async () => {
    show(<InvoicesPage />);
    await screen.findByText("Acme");
    expect(screen.getByRole("columnheader", { name: "Actions" })).toBeTruthy();
  });

  it("extends by whole days", () => {
    const check = (days: string) => recordSchema(EXTEND_FIELDS).safeParse({ days, reason: "x" });
    expect(check("10").success).toBe(true);
    expect(check("1.5").error?.issues[0].message).toBe("Enter a whole number");
    expect(check("-3").error?.issues[0].message).toBe("Cannot be negative");
    expect(check("x").error?.issues[0].message).toBe("Enter a number");
  });
});
