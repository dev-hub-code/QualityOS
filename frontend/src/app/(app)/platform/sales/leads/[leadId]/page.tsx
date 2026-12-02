"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { Activities, blankToNull, LEAD_FIELDS, Owner, useOrganisationOptions, useWorksOn } from "@/components/platform/sales-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import { LEAD_STATUS_LABEL, LEAD_STATUS_OPTIONS, SOURCE_LABEL } from "@/lib/sales";
import type { SalesLead, SalesOpportunity } from "@/lib/types";

export default function SalesLeadPage() {
  const { leadId } = useParams<{ leadId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const path = `/control-center/sales/leads/${leadId}`;
  const { data: lead, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SalesLead>(path) });
  const organisations = useOrganisationOptions();
  const canWork = useWorksOn(lead?.ownerId);
  const [dialog, setDialog] = useState<"change" | "convert" | null>(null);
  if (!lead) return <QueryState error={error} />;
  const open = !["CONVERTED", "DISQUALIFIED"].includes(lead.status);
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={lead.company} subtitle={`${lead.number} · ${SOURCE_LABEL[lead.source]} lead`}>
        <StatusBadge status={lead.status} label={LEAD_STATUS_LABEL[lead.status]} />
      </PageHeader>
      <div className="grid gap-6 md:grid-cols-2">
        <Section
          title="Lead"
          action={
            canWork && lead.status !== "CONVERTED" ? (
              <div className="flex gap-2">
                <Button size="sm" variant="outline" onClick={() => setDialog("change")}>Change</Button>
                {open && <Button size="sm" onClick={() => setDialog("convert")}>Convert to deal</Button>}
              </div>
            ) : undefined
          }
        >
          <Details
            items={[
              ["Contact", lead.contactName ?? "Not recorded"],
              ["Email", lead.email ?? "Not recorded"],
              ["Phone", lead.phone ?? "Not recorded"],
              ["Organisation", lead.organisation ?? "Not a customer yet"],
              ["Notes", lead.notes ?? "None"],
            ]}
          />
          {lead.opportunityId && (
            <p className="mt-3 text-sm">
              <RecordLink href={`/platform/sales/opportunities/${lead.opportunityId}`}>Open the deal</RecordLink>
            </p>
          )}
        </Section>
        <Owner path={path} ownerId={lead.ownerId} ownerName={lead.ownerName} />
      </div>
      <Activities path={path} canWork={canWork && lead.status !== "CONVERTED"} />
      {dialog === "change" && (
        <RecordDialog
          title={`Change ${lead.number}`}
          fields={[
            ...LEAD_FIELDS,
            { name: "status", label: "Status", type: "select", required: true, options: LEAD_STATUS_OPTIONS },
            ...(organisations.length > 0
              ? [{ name: "tenantId", label: "Organisation, if already a customer", type: "select" as const, options: organisations }]
              : []),
          ]}
          record={lead}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(path, { ...blankToNull(values), tenantId: values.tenantId || lead.tenantId || null, version: lead.version });
            await refresh();
          }}
        />
      )}
      {dialog === "convert" && (
        <RecordDialog
          title={`Convert ${lead.number} to a deal`}
          fields={[
            { name: "name", label: "Deal", required: true },
            { name: "value", label: "Value a year (₹)", type: "decimal", required: true },
            { name: "expectedCloseOn", label: "Expected to close", type: "date" },
          ]}
          record={{ name: `${lead.company} rollout` }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            const deal = await api.post<SalesOpportunity>(`${path}/convert`, { ...blankToNull(values), version: lead.version });
            router.push(`/platform/sales/opportunities/${deal.id}`);
          }}
        />
      )}
    </div>
  );
}
