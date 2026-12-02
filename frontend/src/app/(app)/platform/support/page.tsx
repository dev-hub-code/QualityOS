"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import { nextClock, PRIORITY_LABEL, PRIORITY_OPTIONS, TICKET_STATUS_LABEL, TONE_CLASS } from "@/lib/support";
import type { OrganisationDetail, OrganisationList, SupportDeskEntry, SupportError } from "@/lib/types";

const OPEN_FIELDS: FieldDef[] = [
  { name: "subject", label: "Subject", required: true },
  { name: "note", label: "First internal note", type: "textarea", required: true },
];
const time = (value: string) => new Date(value).toLocaleString("en-IN", { dateStyle: "medium", timeStyle: "short" });

function SlaBadge({ ticket }: { ticket: SupportDeskEntry }) {
  if (ticket.status === "CLOSED") return <span className="text-xs text-muted-foreground">Closed</span>;
  const clock = nextClock(ticket.sla);
  return (
    <span className={`inline-block rounded-full px-2 py-0.5 text-xs ${TONE_CLASS[clock.tone]}`}>
      {clock.name}: {clock.text}
    </span>
  );
}

function Tickets({ tenantId, view = "ALL", filters = {} }: { tenantId?: string; view?: string; filters?: Record<string, string> }) {
  const params = new URLSearchParams({ view, ...(tenantId && { tenantId }), ...filters, size: "50" });
  const path = `/control-center/support/tickets?${params}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<SupportDeskEntry>>(path),
    placeholderData: keepPreviousData,
  });
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0) return <p className="text-sm text-muted-foreground">No tickets.</p>;
  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Ticket</TableHead>
            <TableHead>Organisation</TableHead>
            <TableHead>Priority</TableHead>
            <TableHead>Status</TableHead>
            <TableHead>With</TableHead>
            <TableHead>Service level</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.items.map((ticket) => (
            <TableRow key={ticket.id}>
              <TableCell className="max-w-72 font-medium">
                <Link href={`/platform/support/tickets/${ticket.id}`} className="hover:underline">
                  <span className="mr-2 text-muted-foreground">{ticket.number}</span>
                  {ticket.subject}
                </Link>
                {ticket.raisedByCustomer && <span className="ml-2 text-xs text-muted-foreground">from customer</span>}
                {!ticket.triaged && <span className="ml-2 text-xs text-amber-700">not triaged</span>}
              </TableCell>
              <TableCell className="max-w-48 truncate">{ticket.organisation}</TableCell>
              <TableCell>{PRIORITY_LABEL[ticket.priority]}</TableCell>
              <TableCell><StatusBadge status={ticket.status} /></TableCell>
              <TableCell>{ticket.assigneeName ?? <span className="text-muted-foreground">Nobody</span>}</TableCell>
              <TableCell><SlaBadge ticket={ticket} /></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {data.totalItems > data.items.length && (
        <p className="mt-2 text-xs text-muted-foreground">Showing {data.items.length} of {data.totalItems}. Narrow the search to see others.</p>
      )}
    </div>
  );
}

const VIEWS = [
  ["MINE", "My tickets"],
  ["UNASSIGNED", "Nobody has"],
  ["ALL", "All tickets"],
] as const;

function Queue() {
  const [view, setView] = useState<string>("MINE");
  const [status, setStatus] = useState("");
  const [priority, setPriority] = useState("");
  const [breached, setBreached] = useState(false);
  const [search, setSearch] = useState("");
  const filters = {
    ...(status && { status }),
    ...(priority && { priority }),
    ...(breached && { breached: "true" }),
    ...(search.trim() && { search: search.trim() }),
  };
  return (
    <Section title="Tickets">
      <div role="tablist" aria-label="Which tickets" className="mb-3 flex flex-wrap gap-2">
        {VIEWS.map(([value, label]) => (
          <Button key={value} role="tab" aria-selected={view === value} size="sm" variant={view === value ? "default" : "outline"} onClick={() => setView(value)}>
            {label}
          </Button>
        ))}
      </div>
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <div className="space-y-1.5">
          <Label htmlFor="ticket-search">Number or words</Label>
          <Input id="ticket-search" className="w-56" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="ticket-filter">Status</Label>
          <select id="ticket-filter" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">Any</option>
            {Object.entries(TICKET_STATUS_LABEL).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="ticket-priority">Priority</Label>
          <select id="ticket-priority" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={priority} onChange={(event) => setPriority(event.target.value)}>
            <option value="">Any</option>
            {PRIORITY_OPTIONS.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
        <label className="flex h-9 items-center gap-2 text-sm">
          <input type="checkbox" checked={breached} onChange={(event) => setBreached(event.target.checked)} />
          Missed a target
        </label>
      </div>
      <Tickets view={view} filters={filters} />
    </Section>
  );
}

function Customer({ tenantId }: { tenantId: string }) {
  const refresh = useRefresh();
  const manage = usePermission("PLATFORM_SUPPORT_WORK");
  const seesBilling = usePermission("PLATFORM_BILLING_VIEW");
  const [opening, setOpening] = useState(false);
  const path = `/platform/organisations/${tenantId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<OrganisationDetail>(path) });
  const errorsPath = `/platform/support/organisations/${tenantId}/errors`;
  const { data: errors } = useQuery({ queryKey: [errorsPath], queryFn: () => api.get<SupportError[]>(errorsPath) });
  if (!data) return <QueryState error={error} />;
  const outstanding = data.invoices.filter((invoice) => invoice.status === "ISSUED");
  return (
    <div className="space-y-6">
      <Section
        title={data.name}
        action={<RecordLink href={`/platform/organisations/${tenantId}`}>Open organisation</RecordLink>}
      >
        <Details
          items={[
            ["Contact email", data.contactEmail ?? "Not recorded"],
            ["GSTIN", data.gstin ?? "Not recorded"],
            ["Plan", data.subscription.planName],
            ["Subscription", `${data.subscription.state.replace("_", " ").toLowerCase()}, to ${formatDate(data.subscription.endsAt)}`],
            ...(seesBilling ? ([["Open invoices", outstanding.length]] as [string, number][]) : []),
            ["Users", data.subscription.users],
            ["Facilities", data.subscription.facilities],
            ["State", data.suspendedAt ? "Suspended" : "Active"],
          ]}
        />
      </Section>
      <Section title="Tickets" action={manage ? <Button size="sm" onClick={() => setOpening(true)}>New ticket</Button> : undefined}>
        <Tickets tenantId={tenantId} />
      </Section>
      <Section title="Failed emails in the last 30 days">
        {!errors || errors.length === 0 ? (
          <p className="text-sm text-muted-foreground">None.</p>
        ) : (
          <ul className="space-y-1 text-sm">
            {errors.map((failure) => (
              <li key={`${failure.occurredAt}${failure.template}`}>
                {time(failure.occurredAt)}: {failure.template}, {failure.errorType ?? "unknown error"}
              </li>
            ))}
          </ul>
        )}
      </Section>
      {opening && (
        <RecordDialog
          title={`New ticket for ${data.name}`}
          fields={OPEN_FIELDS}
          onClose={() => setOpening(false)}
          onSubmit={async (values) => {
            await api.post("/platform/support/tickets", { ...values, tenantId });
            await refresh();
          }}
        />
      )}
    </div>
  );
}

export default function PlatformSupportPage() {
  const [q, setQ] = useState("");
  const [tenantId, setTenantId] = useState("");
  const path = `/platform/organisations?q=${encodeURIComponent(q)}&size=8`;
  const { data: found } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<OrganisationList>(path),
    enabled: q.trim().length > 1,
  });
  return (
    <div className="space-y-6">
      <PageHeader
        title="Support console"
        subtitle="Account facts only. Support cannot open a customer's quality records. Customers see the requests they raised and your replies, never internal notes or tickets you open."
      />
      <div className="max-w-md space-y-1.5">
        <Label htmlFor="support-search">Find an organisation</Label>
        <Input id="support-search" placeholder="Name, email or GSTIN" value={q} onChange={(event) => setQ(event.target.value)} />
      </div>
      {q.trim().length > 1 && found && (
        <ul className="max-w-md divide-y rounded-md border">
          {found.items.map((row) => (
            <li key={row.tenantId}>
              <button
                type="button"
                className="w-full px-3 py-2 text-left text-sm hover:bg-muted"
                onClick={() => {
                  setTenantId(row.tenantId);
                  setQ("");
                }}
              >
                {row.organizationName}
              </button>
            </li>
          ))}
          {found.items.length === 0 && <li className="px-3 py-2 text-sm text-muted-foreground">No organisations match.</li>}
        </ul>
      )}
      {tenantId ? <Customer key={tenantId} tenantId={tenantId} /> : <Queue />}
    </div>
  );
}
