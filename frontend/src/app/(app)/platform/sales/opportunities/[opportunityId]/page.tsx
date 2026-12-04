"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { Activities, blankToNull, Owner, useOrganisationOptions, useWorksOn } from "@/components/platform/sales-parts";
import { ProposalDialog } from "@/components/platform/proposal-dialog";
import { RecordStep } from "@/components/platform/pipeline-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { PROPOSAL_STATUS_LABEL, rupees, STAGE_LABEL, STAGE_OPTIONS } from "@/lib/sales";
import type { SalesOpportunity, SalesProposal } from "@/lib/types";

function Proposals({ deal, canWork }: { deal: SalesOpportunity; canWork: boolean }) {
  const router = useRouter();
  const [drafting, setDrafting] = useState(false);
  const path = `/control-center/sales/opportunities/${deal.id}/proposals`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SalesProposal[]>(path) });
  const closed = ["WON", "LOST"].includes(deal.stage);
  return (
    <Section title="Proposals" action={canWork && !closed ? <Button size="sm" onClick={() => setDrafting(true)}>New proposal</Button> : undefined}>
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">None yet.</p>
      ) : (
        <div className="overflow-x-auto">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Proposal</TableHead>
                <TableHead>Plan</TableHead>
                <TableHead>Discount</TableHead>
                <TableHead>Price</TableHead>
                <TableHead>Status</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((proposal) => (
                <TableRow key={proposal.id}>
                  <TableCell className="font-medium">
                    <Link href={`/platform/sales/proposals/${proposal.id}`} className="hover:underline">{proposal.number}</Link>
                  </TableCell>
                  <TableCell>{proposal.planName}, {proposal.billingPeriod === "MONTHLY" ? "monthly" : "annual"}</TableCell>
                  <TableCell>{proposal.discountPercent}%</TableCell>
                  <TableCell>{rupees(proposal.netPrice)}</TableCell>
                  <TableCell><StatusBadge status={proposal.status} label={PROPOSAL_STATUS_LABEL[proposal.status]} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {drafting && (
        <ProposalDialog
          title={`New proposal for ${deal.name}`}
          onClose={() => setDrafting(false)}
          onSubmit={async (body) => {
            const proposal = await api.post<SalesProposal>(path, body);
            router.push(`/platform/sales/proposals/${proposal.id}`);
          }}
        />
      )}
    </Section>
  );
}

export default function SalesOpportunityPage() {
  const { opportunityId } = useParams<{ opportunityId: string }>();
  const refresh = useRefresh();
  const path = `/control-center/sales/opportunities/${opportunityId}`;
  const { data: deal, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SalesOpportunity>(path) });
  const organisations = useOrganisationOptions();
  const canWork = useWorksOn(deal?.ownerId);
  const [changing, setChanging] = useState(false);
  if (!deal) return <QueryState error={error} />;
  const closed = ["WON", "LOST"].includes(deal.stage);
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={deal.name} subtitle={`${deal.number} · ${deal.company}`}>
        <StatusBadge status={deal.stage} label={STAGE_LABEL[deal.stage]} />
      </PageHeader>
      <RecordStep key={deal.version} pipeline="OPPORTUNITY" id={deal.id} works={canWork} />
      <div className="grid gap-6 md:grid-cols-2">
        <Section title="Deal" action={canWork && !closed ? <Button size="sm" variant="outline" onClick={() => setChanging(true)}>Change</Button> : undefined}>
          <Details
            items={[
              ["Value a year", rupees(deal.value)],
              ["Expected to close", deal.expectedCloseOn ?? "Not set"],
              ["Organisation", deal.organisation ?? "Not a customer yet"],
              ...(deal.lostReason ? ([["Lost because", deal.lostReason]] as [string, string][]) : []),
            ]}
          />
          {deal.leadId && (
            <p className="mt-3 text-sm">
              From lead <RecordLink href={`/platform/sales/leads/${deal.leadId}`}>{deal.leadNumber}</RecordLink>
            </p>
          )}
          {deal.stage === "WON" && (
            <p className="mt-3 text-xs text-muted-foreground">
              Won. The organisation&apos;s plan is not changed by this: Finance changes it in billing.
            </p>
          )}
        </Section>
        <Owner path={path} ownerId={deal.ownerId} ownerName={deal.ownerName} />
      </div>
      <Proposals deal={deal} canWork={canWork} />
      <Activities path={path} canWork={canWork} />
      {changing && (
        <RecordDialog
          title={`Change ${deal.number}`}
          fields={[
            { name: "name", label: "Deal", required: true },
            { name: "value", label: "Value a year (₹)", type: "decimal", required: true },
            { name: "expectedCloseOn", label: "Expected to close", type: "date" },
            { name: "stage", label: "Stage", type: "select", required: true, options: STAGE_OPTIONS },
            { name: "lostReason", label: "Why it was lost, if lost" },
            ...(organisations.length > 0
              ? [{ name: "tenantId", label: "Organisation, if already a customer", type: "select" as const, options: organisations }]
              : []),
          ]}
          record={deal}
          onClose={() => setChanging(false)}
          onSubmit={async (values) => {
            await api.put(path, { ...blankToNull(values), tenantId: values.tenantId || deal.tenantId || null, version: deal.version });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
