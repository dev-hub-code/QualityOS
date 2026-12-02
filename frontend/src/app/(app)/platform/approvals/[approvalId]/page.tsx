"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { Details, PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { actionLabel, APPROVAL_STATUS_LABEL, progress, whyNotDecide } from "@/lib/decisions";
import type { Approval } from "@/lib/types";

type Choice = "APPROVED" | "REJECTED" | "WITHDRAW";

export default function ApprovalPage() {
  const { approvalId } = useParams<{ approvalId: string }>();
  const path = `/control-center/approvals/${approvalId}`;
  const refresh = useRefresh();
  const { data: approval, error } = useQuery({ queryKey: [path], queryFn: () => api.get<Approval>(path) });
  const [choice, setChoice] = useState<Choice | null>(null);
  if (!approval) return <QueryState error={error} />;
  const why = whyNotDecide(approval);
  const approvals = approval.actions.filter(({ action }) => action === "APPROVED").length;
  return (
    <div className="space-y-6">
      <PageHeader
        title={approval.title}
        subtitle={
          <>
            {approval.number}{" "}
            <StatusBadge status={approval.status} label={APPROVAL_STATUS_LABEL[approval.status]} />
          </>
        }
      >
        {approval.mayWithdraw && (
          <Button variant="outline" onClick={() => setChoice("WITHDRAW")}>
            Withdraw
          </Button>
        )}
        {approval.mayDecide && (
          <>
            <Button variant="outline" onClick={() => setChoice("REJECTED")}>
              Reject
            </Button>
            <Button onClick={() => setChoice("APPROVED")}>Approve</Button>
          </>
        )}
      </PageHeader>
      {why && <p className="text-sm text-muted-foreground">{why}</p>}
      <Section title="Request">
        <Details
          items={[
            ["Rule", approval.ruleName],
            ["Progress", progress(approval.status, approvals, approval.approvalsNeeded)],
            ["Asked by", `${approval.requestedByName}, ${formatDateTime(approval.createdAt)}`],
            ["Department", approval.departmentName ?? "—"],
            ["Team", approval.teamName ?? "—"],
            ["Whoever asked may approve", approval.selfApproval ? "Yes" : "No"],
            ...(approval.decidedAt ? [["Decided", formatDateTime(approval.decidedAt)] as [string, string]] : []),
          ]}
        />
        {approval.details && <p className="mt-4 whitespace-pre-wrap text-sm">{approval.details}</p>}
      </Section>
      <Section title="Decisions">
        {approval.actions.length === 0 ? (
          <p className="text-sm text-muted-foreground">Nobody has decided yet.</p>
        ) : (
          <ol aria-label="Decisions" className="space-y-3 border-l pl-4 text-sm">
            {approval.actions.map((action, index) => (
              <li key={index}>
                <div className="font-medium">
                  {actionLabel(action.action)}: {action.actor}
                </div>
                <div className="text-muted-foreground">{formatDateTime(action.actedAt)}</div>
                {action.note && <p className="whitespace-pre-wrap">{action.note}</p>}
              </li>
            ))}
          </ol>
        )}
      </Section>
      {approval.escalations.length > 0 && (
        <Section title="Escalations">
          <ul aria-label="Escalations" className="space-y-1 text-sm">
            {approval.escalations.map((escalation, index) => (
              <li key={index}>
                Escalated to {escalation.escalatedTo ?? "nobody (no manager or department head)"},{" "}
                {formatDateTime(escalation.escalatedAt)}
                {escalation.acknowledgedAt && `, seen ${formatDateTime(escalation.acknowledgedAt)}`}
              </li>
            ))}
          </ul>
        </Section>
      )}
      {choice && (
        <RecordDialog
          title={choice === "APPROVED" ? `Approve ${approval.number}` : choice === "REJECTED" ? `Reject ${approval.number}` : `Withdraw ${approval.number}`}
          fields={[
            {
              name: "note",
              label: choice === "REJECTED" ? "Why it is rejected" : "Note (optional)",
              type: "textarea",
              required: choice === "REJECTED",
            },
          ]}
          onClose={() => setChoice(null)}
          onSubmit={async ({ note }) => {
            if (choice === "WITHDRAW") await api.post(`${path}/withdraw`, { note });
            else await api.post(`${path}/decision`, { decision: choice, note });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
