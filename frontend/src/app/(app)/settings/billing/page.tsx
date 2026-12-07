"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useCallback, useState } from "react";
import { CreditNotes, InvoiceNote } from "@/components/billing/credit-notes";
import { OpenInvoice } from "@/components/billing/open-invoice";
import { offerFits, PromotionCode } from "@/components/billing/promotion-code";
import {
  formatDate,
  formatMoney,
} from "@/components/billing/subscription-banner";
import {
  PageHeader,
  QueryState,
  Section,
  StatusBadge,
  useAction,
} from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { api } from "@/lib/api";
import { storageText, usageText } from "@/lib/usage";
import type {
  PromotionOffer,
  BillingCycle,
  Invoice,
  OrderConfirmation,
  Payment,
  PaymentGateway,
  Plan,
  Subscription,
} from "@/lib/types";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { useMe } from "@/hooks/use-me";
import { formatCalendarDay } from "@/lib/dates";
import { refreshAfterChange } from "@/lib/refresh";

const STATE: Record<Subscription["state"], string> = {
  TRIAL: "Trial",
  ACTIVE: "Active",
  GRACE: "Ended, grace period",
  READ_ONLY: "Read-only",
};

const RETURNED: Record<OrderConfirmation["status"], string> = {
  PAID: "Payment received. Thank you.",
  CREATING:
    "This payment has not reached us yet. If money left your account, it will show here shortly. Please do not pay again.",
  ACTIVE:
    "This payment has not reached us yet. If money left your account, it will show here shortly. Please do not pay again.",
  NEEDS_REVIEW:
    "We received a payment that could not be applied to this invoice. Please contact support. You do not need to pay again.",
  ABANDONED:
    "This payment was not completed, and no money was taken for it. You can pay the invoice again.",
};

function limit(used: number, max: number | null) {
  return max === null ? `${used}, no limit` : `${used} of ${max}`;
}

function PlanCard({
  plan,
  cycle,
  current,
  onChoose,
  pending,
  offer,
}: {
  plan: Plan;
  cycle: BillingCycle;
  current: boolean;
  onChoose: () => void;
  pending: boolean;
  offer: PromotionOffer | null;
}) {
  const price = cycle === "ANNUAL" ? plan.annualPrice : plan.monthlyPrice;
  return (
    <div className="flex flex-col gap-2 glass rounded-2xl p-4">
      <h3 className="font-medium">{plan.name}</h3>
      <p className="text-sm text-muted-foreground">{plan.description}</p>
      <p className="text-xl font-semibold">
        {price === null ? "Custom" : formatMoney(price)}
        {price !== null && (
          <span className="text-sm font-normal text-muted-foreground">
            {" "}
            a {cycle === "ANNUAL" ? "year" : "month"}, plus GST
          </span>
        )}
      </p>
      {offer && price !== null && (
        <p className="text-sm font-medium text-primary">
          {formatMoney(price - Math.round(price * offer.percent) / 100)} on the
          first invoice with {offer.code}
        </p>
      )}
      <p className="text-sm text-muted-foreground">
        {plan.maxUsers ?? "Unlimited"} users,{" "}
        {plan.maxFacilities ?? "unlimited"}{" "}
        {plan.maxFacilities === 1 ? "facility" : "facilities"}
      </p>
      <div className="mt-auto pt-2">
        {price === null ? (
          <p className="text-sm text-muted-foreground">
            Contact us to agree this plan.
          </p>
        ) : (
          <Button
            size="sm"
            variant={current ? "default" : "outline"}
            disabled={pending}
            onClick={onChoose}
          >
            {current ? "Renew" : `Choose ${plan.name}`}
          </Button>
        )}
      </div>
    </div>
  );
}

// Billing belongs to whoever holds SUBSCRIPTION_MANAGE. Others who open the address see why, not a page of
// failing requests and buttons the server refuses.
export default function BillingPage() {
  const me = useMe();
  if (!me.data) return <QueryState error={me.error} />;
  if (!me.data.permissions.includes("SUBSCRIPTION_MANAGE")) {
    return <p>You do not have permission to do this.</p>;
  }
  return <Billing />;
}

function Billing() {
  const confirm = useConfirm();
  const { run, pending, message } = useAction();
  const [cycle, setCycle] = useState<BillingCycle>("MONTHLY");
  const [offer, setOffer] = useState<PromotionOffer | null>(null);
  const get = <T,>(path: string) => ({
    queryKey: [path],
    queryFn: () => api.get<T>(path),
  });
  const subscription = useQuery(get<Subscription>("/subscription"));
  const plans = useQuery(get<Plan[]>("/subscription/plans"));
  const invoices = useQuery(get<Invoice[]>("/subscription/invoices"));
  const payments = useQuery(get<Payment[]>("/subscription/payments"));
  const gateway = useQuery(
    get<PaymentGateway>("/subscription/payment-gateway"),
  );
  const queryClient = useQueryClient();
  const [returned, setReturned] = useState("");
  const [failed, setFailed] = useState("");
  // A payment reported made that has not reached us yet: not to be made again until we know.
  const [awaited, setAwaited] = useState<{
    orderId: string;
    invoiceId: string;
  }>();

  // After Razorpay's checkout closes. Only the order is taken from it; the backend asks Razorpay what happened.
  const confirmOrder = useCallback(
    (invoiceId: string, orderId: string, outcome: "paid" | "closed") => {
      api
        .post<OrderConfirmation>(
          `/subscription/gateway-orders/${encodeURIComponent(orderId)}/confirm`,
        )
        .then(({ status }) => {
          const unknown = status === "CREATING" || status === "ACTIVE";
          setAwaited(
            outcome === "paid" && unknown ? { orderId, invoiceId } : undefined,
          );
          // Closed without paying: nothing to say, unless money arrived all the same.
          setReturned(
            outcome === "closed" &&
              status !== "PAID" &&
              status !== "NEEDS_REVIEW"
              ? ""
              : RETURNED[status],
          );
        })
        .catch((error: Error) => {
          if (outcome === "paid") setAwaited({ orderId, invoiceId });
          setReturned(error.message);
        })
        .finally(() => refreshAfterChange(queryClient));
    },
    [queryClient],
  );

  const current = subscription.data;
  if (!current) return <QueryState error={subscription.error} />;
  const number = (invoiceId: string) =>
    invoices.data?.find((invoice) => invoice.id === invoiceId)?.invoiceNumber;
  const open = invoices.data?.find((invoice) => invoice.status === "ISSUED");
  return (
    <div className="space-y-6">
      <PageHeader title="Billing" subtitle={`${current.planName} plan`} />
      {message && <p className="text-sm text-destructive">{message}</p>}
      {returned && (
        <p
          role="status"
          className="rounded-md border bg-muted px-3 py-2 text-sm"
        >
          {returned}
        </p>
      )}
      <Section title="Subscription">
        <dl className="grid gap-3 text-sm sm:grid-cols-2 lg:grid-cols-4">
          <div>
            <dt className="text-muted-foreground">Status</dt>
            <dd>{STATE[current.state]}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">
              {current.cancelledAt ? "Ends" : "Renews or ends"}
            </dt>
            <dd>{formatDate(current.endsAt)}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">
              Users, with pending invitations
            </dt>
            <dd>{limit(current.users, current.maxUsers)}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Facilities</dt>
            <dd>{limit(current.facilities, current.maxFacilities)}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Storage</dt>
            <dd>{storageText(current.storageBytes, current.maxStorageMb)}</dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Inspections this month</dt>
            <dd>
              {usageText(
                current.inspectionsThisMonth,
                current.maxMonthlyInspections,
              )}
            </dd>
          </div>
          <div>
            <dt className="text-muted-foreground">Attachments</dt>
            <dd>{usageText(current.attachments, current.maxAttachments)}</dd>
          </div>
        </dl>
        <div className="mt-4">
          {current.cancelledAt ? (
            <>
              <p className="mb-2 text-sm text-muted-foreground">
                Cancelled. It runs until the date above.
              </p>
              <Button
                size="sm"
                variant="outline"
                disabled={pending}
                onClick={() => run(() => api.post("/subscription/resume"))}
              >
                Keep subscription
              </Button>
            </>
          ) : (
            <Button
              size="sm"
              variant="outline"
              disabled={pending}
              onClick={() =>
                confirm({
                  title: "Cancel your subscription?",
                  description:
                    "It runs to the end of the period already paid for, then ends. You can keep it at any time before then." +
                    (open
                      ? ` Invoice ${open.invoiceNumber} stays open, but you do not need to pay it. Paying it keeps your subscription.`
                      : ""),
                  confirmLabel: "Cancel subscription",
                  danger: true,
                }).then((ok) => {
                  if (ok) void run(() => api.post("/subscription/cancel"));
                })
              }
            >
              Cancel subscription
            </Button>
          )}
        </div>
      </Section>
      {failed && (
        <p role="alert" className="text-sm text-destructive">
          {failed}
        </p>
      )}
      <OpenInvoice
        invoice={open}
        gateway={gateway.data}
        cancelled={current.cancelledAt != null}
        // Only while that invoice is still the one to pay.
        awaiting={awaited !== undefined && awaited.invoiceId === open?.id}
        onCheck={() =>
          awaited && confirmOrder(awaited.invoiceId, awaited.orderId, "paid")
        }
        onDone={confirmOrder}
        onFailed={(text) => {
          setFailed(text);
          // The server may have replaced the invoice, or found it paid.
          if (text) void refreshAfterChange(queryClient);
        }}
      />
      <Section title="Plans">
        <fieldset className="mb-4 flex gap-4 text-sm">
          <legend className="sr-only">Billing period</legend>
          {(["MONTHLY", "ANNUAL"] as const).map((value) => (
            <label key={value} className="flex items-center gap-1.5">
              <input
                type="radio"
                name="cycle"
                checked={cycle === value}
                onChange={() => setCycle(value)}
              />
              {value === "MONTHLY" ? "Monthly" : "Annual"}
            </label>
          ))}
        </fieldset>
        <PromotionCode
          plans={plans.data ?? []}
          offer={offer}
          onOffer={setOffer}
        />
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {plans.data?.map((plan) => {
            const fits = offerFits(offer, plan.id, cycle);
            return (
              <PlanCard
                key={plan.id}
                plan={plan}
                cycle={cycle}
                current={plan.code === current.planCode}
                pending={pending}
                offer={fits ? offer : null}
                onChoose={() =>
                  confirm({
                    title: `Choose the ${plan.name} plan?`,
                    description:
                      "We issue an invoice for it. The plan starts once that invoice is paid, and choosing another plan replaces it." +
                      (fits && offer
                        ? ` ${offer.code} takes ${offer.percent}% off that invoice.`
                        : ""),
                    confirmLabel: `Choose ${plan.name}`,
                  }).then((ok) => {
                    if (ok)
                      void run(async () => {
                        await api.post("/subscription/plan", {
                          planId: plan.id,
                          cycle,
                          promotionCode: fits ? offer?.code : null,
                        });
                        if (fits) setOffer(null);
                      });
                  })
                }
              />
            );
          })}
        </div>
      </Section>
      <Section title="Invoices">
        {invoices.data?.length === 0 ? (
          <p className="text-sm text-muted-foreground">No invoices yet.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Invoice</TableHead>
                  <TableHead>Plan</TableHead>
                  <TableHead>Issued</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead className="text-right">Total</TableHead>
                  <TableHead>
                    <span className="sr-only">Download</span>
                  </TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {invoices.data?.map((invoice) => (
                  <TableRow key={invoice.id}>
                    <TableCell>{invoice.invoiceNumber}</TableCell>
                    <TableCell className="whitespace-normal">
                      {invoice.planName}
                      <InvoiceNote invoice={invoice} />
                    </TableCell>
                    <TableCell>{formatCalendarDay(invoice.issuedOn)}</TableCell>
                    <TableCell>
                      <StatusBadge status={invoice.status} />
                    </TableCell>
                    <TableCell className="text-right">
                      {formatMoney(invoice.total)}
                    </TableCell>
                    <TableCell>
                      <a
                        className="underline"
                        aria-label={`PDF of invoice ${invoice.invoiceNumber}`}
                        href={`/api/v1/subscription/invoices/${invoice.id}/pdf`}
                      >
                        PDF
                      </a>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      <CreditNotes path="/subscription" />
      <Section title="Payment history">
        {payments.data?.length === 0 ? (
          <p className="text-sm text-muted-foreground">No payments yet.</p>
        ) : (
          <ul className="divide-y text-sm">
            {payments.data?.map((payment) => (
              <li
                key={payment.id}
                className="flex flex-wrap items-center gap-2 py-1.5"
              >
                <span>{formatDate(payment.occurredAt)}</span>
                <span>{formatMoney(payment.amount)}</span>
                <StatusBadge status={payment.status} />
                <span className="text-muted-foreground">
                  {number(payment.invoiceId)}, {payment.providerReference}
                  {payment.failureReason && `: ${payment.failureReason}`}
                </span>
              </li>
            ))}
          </ul>
        )}
      </Section>
    </div>
  );
}
