"use client";

import { PayOnline } from "@/components/billing/pay-online";
import { formatMoney } from "@/components/billing/subscription-banner";
import { Button } from "@/components/ui/button";
import { formatCalendarDay } from "@/lib/dates";
import type { Invoice, PaymentGateway } from "@/lib/types";

/**
 * The invoice to pay, and whether it may be paid now. It may not while money that could not be used is being looked at,
 * or while a payment reported made has yet to reach us: paying then would pay twice.
 */
export function OpenInvoice({
  invoice,
  gateway,
  cancelled,
  awaiting,
  onCheck,
  onDone,
  onFailed,
}: {
  invoice: Invoice | undefined;
  gateway: PaymentGateway | undefined;
  cancelled: boolean;
  awaiting: boolean;
  onCheck: () => void;
  onDone: (invoiceId: string, orderId: string, outcome: "paid" | "closed") => void;
  onFailed: (message: string) => void;
}) {
  const inReview = gateway?.paymentInReview ?? false;
  if (!invoice && !inReview) return null;
  return (
    <div className="rounded-md border bg-muted px-3 py-2 text-sm">
      {inReview && (
        <p role="status">
          We received a payment that could not be applied to an invoice. Please contact support. You do not need to pay
          again.
        </p>
      )}
      {invoice && (
        <p role="status">
          Invoice {invoice.invoiceNumber} for {formatMoney(invoice.total)}{" "}
          {cancelled
            ? "is still open. You cancelled, so you do not need to pay it. Paying it keeps your subscription."
            : `is due by ${formatCalendarDay(invoice.dueOn)}. The ${invoice.planName} plan starts once it is paid. Choosing another plan replaces this invoice.`}
        </p>
      )}
      {invoice && !inReview && awaiting && (
        <div className="mt-3 flex flex-wrap items-center gap-3">
          <Button size="sm" variant="outline" onClick={onCheck}>
            Check payment again
          </Button>
          <span className="text-muted-foreground">Please do not pay again until we know.</span>
        </div>
      )}
      {invoice && !inReview && !awaiting && gateway?.available && (
        <PayOnline
          invoice={invoice}
          testMode={gateway.mode === "sandbox"}
          onDone={(orderId, outcome) => onDone(invoice.id, orderId, outcome)}
          onFailed={onFailed}
        />
      )}
    </div>
  );
}
