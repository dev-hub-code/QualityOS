"use client";

import { useQuery } from "@tanstack/react-query";
import { formatMoney } from "@/components/billing/subscription-banner";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { api, ApiError } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import type { InvoicePreview, Plan } from "@/lib/types";

export const REASON_FIELD: FieldDef = { name: "reason", label: "Reason", type: "textarea", required: true };

export const EXTEND_FIELDS: FieldDef[] = [
  { name: "days", label: "Extra days", type: "decimal", whole: true, required: true },
  REASON_FIELD,
];

const PAYMENT_METHODS = [
  { value: "BANK_TRANSFER", label: "Bank transfer" },
  { value: "UPI", label: "UPI" },
  { value: "NEFT", label: "NEFT" },
  { value: "RTGS", label: "RTGS" },
  { value: "IMPS", label: "IMPS" },
  { value: "CHEQUE", label: "Cheque" },
  { value: "OTHER", label: "Other" },
];

const PAYMENT_FIELDS: FieldDef[] = [
  { name: "reference", label: "Bank or UTR reference", required: true },
  { name: "amount", label: "Amount received", type: "decimal", required: true },
  { name: "method", label: "Payment method", type: "select", required: true, options: PAYMENT_METHODS },
  { name: "paidOn", label: "Payment date", type: "date", required: true },
  { name: "notes", label: "Notes", type: "textarea" },
];

interface RecordPaymentDialogProps {
  tenantId: string;
  invoiceId: string;
  invoiceNumber: string;
  amount: number;
  onClose: () => void;
}

export function RecordPaymentDialog({ tenantId, invoiceId, invoiceNumber, amount, onClose }: RecordPaymentDialogProps) {
  const refresh = useRefresh();
  return (
    <RecordDialog
      title={`Record payment for ${invoiceNumber}`}
      fields={PAYMENT_FIELDS}
      record={{ amount: amount.toFixed(2), method: "NEFT", paidOn: new Date().toLocaleDateString("en-CA") }}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post(`/platform/organisations/${tenantId}/invoices/${invoiceId}/payments`, {
          ...values,
          failed: false,
        });
        await refresh();
      }}
    />
  );
}

interface ReasonDialogProps {
  title: string;
  path: string;
  onClose: () => void;
}

/** Every operator action says why, and the reason stays with the organisation's audit trail. */
export function ReasonDialog({ title, path, onClose }: ReasonDialogProps) {
  const refresh = useRefresh();
  return (
    <RecordDialog
      title={title}
      fields={[REASON_FIELD]}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post(path, values);
        await refresh();
      }}
    />
  );
}

const REFUND_FIELDS: FieldDef[] = [
  {
    name: "refundBy",
    label: "Refund",
    type: "select",
    required: true,
    options: [
      { value: "GATEWAY", label: "Back to the card or UPI it was paid with" },
      { value: "BANK", label: "By bank transfer, already made" },
    ],
  },
  { name: "reference", label: "Bank reference, for a bank transfer" },
  { name: "refundedOn", label: "Date of the bank transfer", type: "date" },
  REASON_FIELD,
];

/** Sends money back, through the gateway or as a bank transfer already made. */
export function RefundDialog({ title, path, onClose }: ReasonDialogProps) {
  const refresh = useRefresh();
  return (
    <RecordDialog
      title={title}
      fields={REFUND_FIELDS}
      record={{ refundBy: "GATEWAY" }}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post(path, values);
        await refresh();
      }}
    />
  );
}

/** What raising it will bill, in words. Credit for unused time comes off the price entered, agreed or not. */
export function previewText(preview: InvoicePreview): string {
  const parts = [`Price ${formatMoney(preview.listPrice)} before GST.`];
  if (preview.credit > 0) {
    parts.push(
      `${formatMoney(preview.credit)} credit for ${preview.creditNote?.replace(/^Unused/, "unused")} comes off it, ` +
        "so do not take it off the price yourself. It falls with time, so the invoice can differ by a few paise.",
    );
  }
  if (preview.extraDays > 0) parts.push(`The rest of the credit adds ${preview.extraDays} days.`);
  parts.push(
    preview.total === 0
      ? "Nothing is due, so the plan changes at once."
      : `The invoice is for ${formatMoney(preview.amount)} and ${formatMoney(preview.taxAmount)} GST: ${formatMoney(preview.total)}.`,
  );
  if (preview.replaces) parts.push(`It replaces ${preview.replaces}.`);
  return parts.join(" ");
}

/** Raises an invoice by hand, once the operator has seen what it comes to. */
export function RaiseInvoiceDialog({ tenantId, onClose }: { tenantId: string; onClose: () => void }) {
  const refresh = useRefresh();
  const confirm = useConfirm();
  const plans = useQuery({ queryKey: ["/platform/plans"], queryFn: () => api.get<Plan[]>("/platform/plans") });
  const path = `/platform/organisations/${tenantId}`;
  const fields: FieldDef[] = [
    {
      name: "planId",
      label: "Plan",
      type: "select",
      required: true,
      options: (plans.data ?? []).map((plan) => ({ value: plan.id, label: plan.name })),
    },
    {
      name: "cycle",
      label: "Billing period",
      type: "select",
      required: true,
      options: [
        { value: "MONTHLY", label: "Monthly" },
        { value: "ANNUAL", label: "Annual" },
      ],
    },
    { name: "amount", label: "Amount before GST (blank for list price)", type: "decimal" },
    REASON_FIELD,
  ];
  return (
    <RecordDialog
      title="Raise invoice"
      fields={fields}
      onClose={onClose}
      onSubmit={async (values) => {
        const asked = new URLSearchParams({ planId: String(values.planId), cycle: String(values.cycle) });
        if (values.amount !== null) asked.set("amount", String(values.amount));
        const preview = await api.get<InvoicePreview>(`${path}/invoice-preview?${asked}`);
        const ok = await confirm({
          title: `Raise an invoice for ${formatMoney(preview.total)}?`,
          description: previewText(preview),
          confirmLabel: "Raise invoice",
        });
        if (!ok) throw new ApiError(0, "NOT_RAISED", "The invoice was not raised. Change it and save again, or close this.");
        await api.post(`${path}/invoices`, values);
        await refresh();
      }}
    />
  );
}
