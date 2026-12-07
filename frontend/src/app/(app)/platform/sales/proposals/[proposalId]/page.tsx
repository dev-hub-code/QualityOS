"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { ProposalDialog } from "@/components/platform/proposal-dialog";
import { useFailure, useWorksOn } from "@/components/platform/sales-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { nextSteps, PROPOSAL_STATUS_LABEL, rupees } from "@/lib/sales";
import type { SalesOpportunity, SalesProposal } from "@/lib/types";

const APPROVAL_LABEL: Record<string, string> = {
  PENDING: "Waiting",
  APPROVED: "Approved",
  REJECTED: "Refused",
  WITHDRAWN: "Withdrawn",
};

export default function SalesProposalPage() {
  const { proposalId } = useParams<{ proposalId: string }>();
  const refresh = useRefresh();
  const path = `/control-center/sales/proposals/${proposalId}`;
  const { data: proposal, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SalesProposal>(path) });
  const dealPath = `/control-center/sales/opportunities/${proposal?.opportunityId}`;
  const { data: deal } = useQuery({
    queryKey: [dealPath],
    queryFn: () => api.get<SalesOpportunity>(dealPath),
    enabled: !!proposal,
  });
  const canWork = useWorksOn(deal?.ownerId);
  const { failure, attempt } = useFailure();
  const [revising, setRevising] = useState(false);
  if (!proposal) return <QueryState error={error} />;
  const per = proposal.billingPeriod === "MONTHLY" ? "a month" : "a year";
  const run = (step: ReturnType<typeof nextSteps>[number]) => {
    if (step.revise) return setRevising(true);
    return attempt(async () => {
      if (step.submit) await api.post(`${path}/submit`, { version: proposal.version });
      else await api.post(`${path}/status`, { version: proposal.version, status: step.status });
      await refresh();
    });
  };
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={`Proposal ${proposal.number}`} subtitle={`${proposal.company} · ${proposal.opportunityName}`}>
        <StatusBadge status={proposal.status} label={PROPOSAL_STATUS_LABEL[proposal.status]} />
      </PageHeader>
      <Section
        title="Offer"
        action={<RecordLink href={`/platform/sales/opportunities/${proposal.opportunityId}`}>Open deal {proposal.opportunityNumber}</RecordLink>}
      >
        <Details
          items={[
            ["Plan", `${proposal.planName}, billed ${proposal.billingPeriod === "MONTHLY" ? "monthly" : "annually"}`],
            ["List price", `${rupees(proposal.listPrice)} ${per}`],
            ["Discount", `${proposal.discountPercent}%`],
            ["Offered at", `${rupees(proposal.netPrice)} ${per}`],
            ["Valid until", proposal.validUntil ?? "Not set"],
            ["Drafted by", proposal.createdBy],
            ["Notes", proposal.notes ?? "None"],
          ]}
        />
        {canWork && nextSteps(proposal.status).length > 0 && (
          <div className="mt-4 flex flex-wrap gap-2">
            {nextSteps(proposal.status).map((step) => (
              <Button key={step.label} size="sm" variant={step.status === "WITHDRAWN" || step.revise ? "outline" : "default"} onClick={() => run(step)}>
                {step.label}
              </Button>
            ))}
          </div>
        )}
        {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
        {proposal.status === "ACCEPTED" && (
          <p className="mt-3 text-xs text-muted-foreground">Accepted, and the deal is won. Finance changes the organisation&apos;s plan in billing.</p>
        )}
      </Section>
      <Section title="Approvals">
        {proposal.approvals.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            {proposal.submittedAt ? "The discount was within the limit: no approval was needed." : "Asked for when the proposal is submitted."}
          </p>
        ) : (
          <ul className="space-y-1 text-sm">
            {proposal.approvals.map((approval) => (
              <li key={approval.requestId}>
                <RecordLink href={`/platform/approvals/${approval.requestId}`}>{approval.number}</RecordLink> {approval.ruleName}:{" "}
                {APPROVAL_LABEL[approval.status] ?? approval.status}
                {approval.decidedAt && <span className="text-muted-foreground">, {formatDateTime(approval.decidedAt)}</span>}
              </li>
            ))}
          </ul>
        )}
      </Section>
      {revising && (
        <ProposalDialog
          title={`Change ${proposal.number}`}
          proposal={proposal}
          onClose={() => setRevising(false)}
          onSubmit={async (body) => {
            await api.put(path, { ...body, version: proposal.version });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
