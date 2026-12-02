"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { blankToNull, LEAD_FIELDS, useOrganisationOptions, ViewTabs } from "@/components/platform/sales-parts";
import { PageHeader, QueryState, Section, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { LEAD_STATUS_LABEL, SOURCE_LABEL } from "@/lib/sales";
import type { SalesLead } from "@/lib/types";

export default function SalesLeadsPage() {
  const router = useRouter();
  const works = usePermission("CC_SALES_WORK");
  const organisations = useOrganisationOptions();
  const [view, setView] = useState("MINE");
  const [status, setStatus] = useState("");
  const [search, setSearch] = useState("");
  const [creating, setCreating] = useState(false);
  const params = new URLSearchParams({ view, size: "50", ...(status && { status }), ...(search.trim() && { search: search.trim() }) });
  const path = `/control-center/sales/leads?${params}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<SalesLead>>(path),
    placeholderData: keepPreviousData,
  });
  return (
    <div className="space-y-6">
      <PageHeader title="Leads" subtitle="Companies that may buy. A qualified lead becomes a deal.">
        {works && <Button onClick={() => setCreating(true)}>New lead</Button>}
      </PageHeader>
      <Section title="Leads">
        <ViewTabs view={view} setView={setView} />
        <div className="mb-3 flex flex-wrap items-end gap-3">
          <div className="space-y-1.5">
            <Label htmlFor="lead-search">Number, company or contact</Label>
            <Input id="lead-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="lead-status">Status</Label>
            <select id="lead-status" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={status} onChange={(event) => setStatus(event.target.value)}>
              <option value="">Any</option>
              {Object.entries(LEAD_STATUS_LABEL).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </div>
        </div>
        {!data ? (
          <QueryState error={error} />
        ) : data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">No leads.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Lead</TableHead>
                  <TableHead>Contact</TableHead>
                  <TableHead>Source</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead>Owner</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((lead) => (
                  <TableRow key={lead.id}>
                    <TableCell className="max-w-72 font-medium">
                      <Link href={`/platform/sales/leads/${lead.id}`} className="hover:underline">
                        <span className="mr-2 text-muted-foreground">{lead.number}</span>
                        {lead.company}
                      </Link>
                    </TableCell>
                    <TableCell>{lead.contactName ?? "—"}</TableCell>
                    <TableCell>{SOURCE_LABEL[lead.source]}</TableCell>
                    <TableCell><StatusBadge status={lead.status} label={LEAD_STATUS_LABEL[lead.status]} /></TableCell>
                    <TableCell>{lead.ownerName}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      {creating && (
        <RecordDialog
          title="New lead"
          fields={[
            ...LEAD_FIELDS,
            ...(organisations.length > 0
              ? [{ name: "tenantId", label: "Organisation, if already a customer", type: "select" as const, options: organisations }]
              : []),
          ]}
          record={{ source: "WEBSITE" }}
          onClose={() => setCreating(false)}
          onSubmit={async (values) => {
            const lead = await api.post<SalesLead>("/control-center/sales/leads", blankToNull(values));
            router.push(`/platform/sales/leads/${lead.id}`);
          }}
        />
      )}
    </div>
  );
}
