"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import {
  formatDate,
  formatMoney,
} from "@/components/billing/subscription-banner";
import {
  CreditNoteDialog,
  CreditNotes,
  InvoiceNote,
} from "@/components/billing/credit-notes";
import {
  EXTEND_FIELDS,
  REASON_FIELD,
  ReasonDialog,
  RaiseInvoiceDialog,
  RecordPaymentDialog,
} from "@/components/platform/billing-dialogs";
import { OrganisationHealth } from "@/components/platform/customer-health";
import { HeldActions } from "@/components/platform/held-actions";
import { SupportSessionControl } from "@/components/platform/support-session";
import {
  Details,
  PageHeader,
  QueryState,
  Section,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button, buttonVariants } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, downloadFile } from "@/lib/api";
import { closureText } from "@/lib/organisation-closure";
import type { Invoice, OrganisationDetail } from "@/lib/types";

const megabytes = (bytes: number) => `${(bytes / 1_048_576).toFixed(1)} MB`;
const used = (count: number, limit: number | null) =>
  limit === null ? String(count) : `${count} of ${limit}`;

export default function PlatformOrganisationPage() {
  const billing = usePermission("PLATFORM_BILLING_MANAGE");
  const support = usePermission("PLATFORM_CUSTOMER_MANAGE");
  const mayInvoice = usePermission("PLATFORM_INVOICE_MANAGE");
  const mayExtendTrial = usePermission("PLATFORM_TRIAL_MANAGE");
  const seesBilling = usePermission("PLATFORM_BILLING_VIEW");
  const seesSupport = usePermission("PLATFORM_SUPPORT_VIEW");
  const { organisationId } = useParams<{ organisationId: string }>();
  const path = `/platform/organisations/${organisationId}`;
  const refresh = useRefresh();
  const [action, setAction] = useState<[string, string] | null>(null);
  const [exporting, setExporting] = useState(false);
  const [extending, setExtending] = useState(false);
  const [invoicing, setInvoicing] = useState(false);
  const [paying, setPaying] = useState<Invoice | null>(null);
  const [crediting, setCrediting] = useState<Invoice | null>(null);
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<OrganisationDetail>(path),
  });
  if (!data) return <QueryState error={error} />;
  const { subscription, usage } = data;
  const trialRunning = subscription.state === "TRIAL";
  const outstanding = data.invoices
    .filter((invoice) => invoice.status === "ISSUED")
    .reduce((sum, invoice) => sum + invoice.total, 0);
  return (
    <div className="space-y-6">
      <PageHeader
        title={data.name}
        subtitle="Figures only. The content of this organisation's quality records is not shown here."
      >
        {(billing || support || (mayExtendTrial && trialRunning)) && (
          <Button variant="outline" onClick={() => setExtending(true)}>
            Extend
          </Button>
        )}
        {mayInvoice && (
          <Button variant="outline" onClick={() => setInvoicing(true)}>
            Raise invoice
          </Button>
        )}
        {(billing || support) && trialRunning && (
          <Button
            variant="outline"
            onClick={() => setAction(["End trial", `${path}/trial/end`])}
          >
            End trial
          </Button>
        )}
        {billing &&
          (subscription.cancelledAt ? (
            <Button
              variant="outline"
              onClick={() =>
                setAction(["Resume subscription", `${path}/resume`])
              }
            >
              Resume
            </Button>
          ) : (
            <Button
              variant="outline"
              onClick={() =>
                setAction(["Cancel subscription", `${path}/cancel`])
              }
            >
              Cancel subscription
            </Button>
          ))}
        {data.mayClose &&
          (data.closure ? (
            !data.closure.erasedAt && (
              <Button
                onClick={() =>
                  setAction(["Reopen organisation", `${path}/reopen`])
                }
              >
                Reopen
              </Button>
            )
          ) : (
            <Button
              variant="destructive"
              onClick={() =>
                setAction([
                  "Close organisation (a second Super Admin approves; its data is erased 90 days later)",
                  `${path}/close`,
                ])
              }
            >
              Close organisation
            </Button>
          ))}
        {data.mayClose && !data.closure?.erasedAt && (
          <Button variant="outline" onClick={() => setExporting(true)}>
            Export data
          </Button>
        )}
        {support &&
          !data.closure &&
          (data.suspendedAt ? (
            <Button
              onClick={() =>
                setAction(["Reactivate organisation", `${path}/reactivate`])
              }
            >
              Reactivate
            </Button>
          ) : (
            <Button
              variant="destructive"
              onClick={() =>
                setAction(["Suspend organisation", `${path}/suspend`])
              }
            >
              Suspend
            </Button>
          ))}
      </PageHeader>
      {data.closure && (
        <p
          role="alert"
          className="rounded-md border border-destructive/40 p-3 text-sm"
        >
          Closed on {formatDate(data.closure.closedAt)}: {data.closure.reason}.{" "}
          {closureText(data.closure)}
        </p>
      )}
      {data.suspendedAt && !data.closure && (
        <p
          role="alert"
          className="rounded-md border border-destructive/40 p-3 text-sm"
        >
          Suspended on {formatDate(data.suspendedAt)}: {data.suspensionReason}.
          Members cannot sign in. Their records are untouched.
        </p>
      )}
      {seesSupport && (
        <Section title="Support access">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <SupportSessionControl
              organisationId={organisationId}
              canOpen={support}
            />
          </div>
        </Section>
      )}
      <div className="grid gap-4 xl:grid-cols-2">
        <OrganisationHealth tenantId={data.tenantId} />
        <Section title="Profile">
          <Details
            items={[
              ["Legal name", data.legalName ?? "Not recorded"],
              ["Email", data.contactEmail ?? "Not recorded"],
              ["Phone", data.contactPhone ?? "Not recorded"],
              ["GSTIN", data.gstin ?? "Not recorded"],
              ["Country", data.countryCode],
              ["Time zone", data.timezone],
              ["Registered", formatDate(data.registeredAt)],
            ]}
          />
        </Section>
        <Section title="Subscription">
          <Details
            items={[
              ["Plan", subscription.planName],
              ["State", subscription.state.replace("_", " ").toLowerCase()],
              [
                "Billing",
                subscription.billingCycle?.toLowerCase() ?? "Not yet billed",
              ],
              ["Ends", formatDate(subscription.endsAt)],
              ["Read-only from", formatDate(subscription.readOnlyFrom)],
              [
                "Cancelled",
                subscription.cancelledAt
                  ? formatDate(subscription.cancelledAt)
                  : "No",
              ],
            ]}
          />
        </Section>
        <Section title="Usage">
          <Details
            items={[
              ["Users", used(subscription.users, subscription.maxUsers)],
              [
                "Facilities",
                used(subscription.facilities, subscription.maxFacilities),
              ],
              ...(usage
                ? ([
                    ["Inspections", usage.inspections],
                    ["NCRs", usage.ncrs],
                    ["CAPAs", usage.capas],
                    [
                      "Attachments",
                      `${usage.attachments} (${megabytes(usage.attachmentBytes)})`,
                    ],
                  ] as [string, string | number][])
                : []),
            ]}
          />
        </Section>
        {seesSupport && (
          <Section title="Recent activity">
            {data.activity.length === 0 ? (
              <p className="text-sm text-muted-foreground">
                Nothing recorded yet.
              </p>
            ) : (
              <ul className="space-y-1 text-sm">
                {data.activity.map(
                  ({ action, entityType, occurredAt }, index) => (
                    <li key={index}>
                      {formatDate(occurredAt)}{" "}
                      {action.replaceAll("_", " ").toLowerCase()} ({entityType})
                    </li>
                  ),
                )}
              </ul>
            )}
          </Section>
        )}
      </div>
      {seesBilling && (
        <>
          <Section title={`Invoices (outstanding ${formatMoney(outstanding)})`}>
            <div className="overflow-x-auto">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Invoice</TableHead>
                    <TableHead>Plan</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead>Due</TableHead>
                    <TableHead className="text-right">Total</TableHead>
                    <TableHead>
                      <span className="sr-only">Actions</span>
                    </TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {data.invoices.map((invoice) => (
                    <TableRow key={invoice.id}>
                      <TableCell>{invoice.invoiceNumber}</TableCell>
                      <TableCell className="whitespace-normal">
                        {invoice.planName}
                        <InvoiceNote invoice={invoice} />
                      </TableCell>
                      <TableCell>{invoice.status.toLowerCase()}</TableCell>
                      <TableCell>{formatDate(invoice.dueOn)}</TableCell>
                      <TableCell className="text-right">
                        {formatMoney(invoice.total)}
                      </TableCell>
                      <TableCell className="text-right min-w-36 whitespace-normal [&>*]:m-0.5">
                        {mayInvoice && invoice.status === "ISSUED" && (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => setPaying(invoice)}
                          >
                            Record payment
                          </Button>
                        )}
                        {billing && invoice.status === "PAID" && (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => setCrediting(invoice)}
                          >
                            Credit note
                          </Button>
                        )}
                        <a
                          className={buttonVariants({
                            size: "sm",
                            variant: "outline",
                          })}
                          aria-label={`PDF of invoice ${invoice.invoiceNumber}`}
                          href={`/api/v1${path}/invoices/${invoice.id}/pdf`}
                        >
                          PDF
                        </a>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          </Section>
          <CreditNotes path={path} canRefresh={billing} />
          {seesBilling && <HeldActions tenantId={organisationId} showLimit />}
          <Section title="Payments">
            {data.payments.length === 0 ? (
              <p className="text-sm text-muted-foreground">No payments yet.</p>
            ) : (
              <ul className="space-y-1 text-sm">
                {data.payments.map((payment) => (
                  <li key={payment.id}>
                    {formatDate(payment.paidOn ?? payment.occurredAt)}{" "}
                    {formatMoney(payment.amount)} {payment.status.toLowerCase()}
                    , reference {payment.providerReference}
                    {payment.failureReason && `: ${payment.failureReason}`}
                  </li>
                ))}
              </ul>
            )}
          </Section>
        </>
      )}
      {action && (
        <ReasonDialog
          title={action[0]}
          path={action[1]}
          onClose={() => setAction(null)}
        />
      )}
      {exporting && (
        <RecordDialog
          title="Export all of this organisation's data"
          fields={[REASON_FIELD]}
          onClose={() => setExporting(false)}
          onSubmit={async (values) => {
            await downloadFile(`${path}/export`, values, "organisation.zip");
          }}
        />
      )}
      {extending && (
        <RecordDialog
          title="Extend trial or subscription"
          fields={EXTEND_FIELDS}
          onClose={() => setExtending(false)}
          onSubmit={async (values) => {
            await api.post(`${path}/extend`, values);
            await refresh();
          }}
        />
      )}
      {invoicing && (
        <RaiseInvoiceDialog
          tenantId={organisationId}
          onClose={() => setInvoicing(false)}
        />
      )}
      {crediting && (
        <CreditNoteDialog
          path={path}
          invoice={crediting}
          onClose={() => setCrediting(null)}
        />
      )}
      {paying && (
        <RecordPaymentDialog
          tenantId={data.tenantId}
          invoiceId={paying.id}
          invoiceNumber={paying.invoiceNumber}
          amount={paying.total}
          onClose={() => setPaying(null)}
        />
      )}
    </div>
  );
}
