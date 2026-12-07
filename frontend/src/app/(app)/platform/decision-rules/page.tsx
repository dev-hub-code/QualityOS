"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useApprovalRules } from "@/components/platform/approval-parts";
import { usePlaces } from "@/components/platform/task-parts";
import { PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { hoursLabel, optionalHours } from "@/lib/decisions";
import type { ApprovalRule, ApproverPermission, EscalationRule } from "@/lib/types";

const departmentsOf = (places: { departmentId: string; departmentName: string; teamId: string | null }[]) =>
  places.filter(({ teamId }) => !teamId).map(({ departmentId, departmentName }) => ({ value: departmentId, label: departmentName }));

function ApprovalRuleDialog({ rule, onClose }: { rule?: ApprovalRule; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: places } = usePlaces();
  const { data: permissions } = useQuery({
    queryKey: ["/control-center/approval-rules/permissions"],
    queryFn: () => api.get<ApproverPermission[]>("/control-center/approval-rules/permissions"),
  });
  if (!places || !permissions) return null;
  return (
    <RecordDialog
      title={rule ? `Change ${rule.name}` : "New approval rule"}
      fields={[
        ...(rule ? [] : [{ name: "code", label: "Code", required: true }]),
        { name: "name", label: "Name", required: true },
        { name: "description", label: "Description", type: "textarea" },
        { name: "departmentId", label: "Only for the department", type: "select", options: departmentsOf(places) },
        {
          name: "approverPermission",
          label: "Decided by whoever holds",
          type: "select",
          required: true,
          options: permissions.map(({ code, area, description }) => ({ value: code, label: `${area}: ${description}` })),
        },
        { name: "approvalsNeeded", label: "Approvals needed, from different people", type: "decimal", whole: true, required: true },
        { name: "selfApproval", label: "Whoever asked may be one of them", type: "checkbox" },
        ...(rule ? [{ name: "active", label: "Offered for new requests", type: "checkbox" as const }] : []),
        REASON_FIELD,
      ]}
      record={rule ? { ...rule, approvalsNeeded: String(rule.approvalsNeeded) } : { approverPermission: "CC_APPROVE", approvalsNeeded: "1" }}
      onClose={onClose}
      onSubmit={async (values) => {
        const body = {
          ...values,
          approvalsNeeded: Number(values.approvalsNeeded),
          selfApproval: Boolean(values.selfApproval),
          active: Boolean(values.active),
        };
        if (rule) await api.put(`/control-center/approval-rules/${rule.id}`, { ...body, version: rule.version });
        else await api.post("/control-center/approval-rules", body);
        await refresh();
      }}
    />
  );
}

function EscalationRuleDialog({ rule, onClose }: { rule?: EscalationRule; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: places } = usePlaces();
  if (!places) return null;
  return (
    <RecordDialog
      title={rule ? "Change escalation rule" : "New escalation rule"}
      fields={[
        ...(rule
          ? []
          : [
              {
                name: "subject",
                label: "Escalates",
                type: "select" as const,
                required: true,
                options: [
                  { value: "APPROVAL", label: "Approvals still waiting" },
                  { value: "TASK", label: "Late tasks" },
                ],
              },
              { name: "departmentId", label: "Only for the department", type: "select" as const, options: departmentsOf(places) },
            ]),
        { name: "afterHours", label: "After how many hours", type: "decimal", whole: true, required: true },
        { name: "againAfterHours", label: "Escalate a level up when not seen within how many hours (blank: never)", type: "decimal", whole: true },
        ...(rule ? [{ name: "active", label: "On", type: "checkbox" as const }] : []),
        REASON_FIELD,
      ]}
      record={
        rule
          ? { ...rule, afterHours: String(rule.afterHours), againAfterHours: rule.againAfterHours == null ? "" : String(rule.againAfterHours) }
          : { subject: "APPROVAL", afterHours: "48", againAfterHours: "" }
      }
      onClose={onClose}
      onSubmit={async (values) => {
        const body = { ...values, afterHours: Number(values.afterHours), againAfterHours: optionalHours(values.againAfterHours) };
        if (rule)
          await api.put(`/control-center/escalation-rules/${rule.id}`, {
            ...body,
            active: Boolean(values.active),
            version: rule.version,
          });
        else await api.post("/control-center/escalation-rules", body);
        await refresh();
      }}
    />
  );
}

export default function DecisionRulesPage() {
  const { data: approvalRules, error } = useApprovalRules();
  const { data: escalationRules, error: escalationError } = useQuery({
    queryKey: ["/control-center/escalation-rules"],
    queryFn: () => api.get<EscalationRule[]>("/control-center/escalation-rules"),
  });
  const [editing, setEditing] = useState<{ kind: "approval"; rule?: ApprovalRule } | { kind: "escalation"; rule?: EscalationRule } | null>(null);
  return (
    <div className="space-y-6">
      <PageHeader title="Decision rules" subtitle="Who decides each kind of request, and how long things may wait before they are escalated." />
      <Section
        title="Approval rules"
        action={
          <Button size="sm" onClick={() => setEditing({ kind: "approval" })}>
            New approval rule
          </Button>
        }
      >
        {!approvalRules ? (
          <QueryState error={error} />
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Rule</TableHead>
                <TableHead>Decided by</TableHead>
                <TableHead>Approvals</TableHead>
                <TableHead>Whoever asked</TableHead>
                <TableHead>Where</TableHead>
                <TableHead>Requests</TableHead>
                <TableHead />
              </TableRow>
            </TableHeader>
            <TableBody>
              {approvalRules.map((rule) => (
                <TableRow key={rule.id}>
                  <TableCell>
                    {rule.name} {!rule.active && <StatusBadge status="INACTIVE" label="Off" />}
                  </TableCell>
                  <TableCell>{rule.approverPermission}</TableCell>
                  <TableCell>{rule.approvalsNeeded}</TableCell>
                  <TableCell>{rule.selfApproval ? "May approve" : "May not approve"}</TableCell>
                  <TableCell>{rule.departmentName ?? "Every department"}</TableCell>
                  <TableCell>{rule.requests}</TableCell>
                  <TableCell>
                    <Button size="sm" variant="outline" onClick={() => setEditing({ kind: "approval", rule })}>
                      Change {rule.name}
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Section>
      <Section
        title="Escalation rules"
        action={
          <Button size="sm" onClick={() => setEditing({ kind: "escalation" })}>
            New escalation rule
          </Button>
        }
      >
        {!escalationRules ? (
          <QueryState error={escalationError} />
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Escalates</TableHead>
                <TableHead>Where</TableHead>
                <TableHead>After</TableHead>
                <TableHead>A level up</TableHead>
                <TableHead>Escalated so far</TableHead>
                <TableHead />
              </TableRow>
            </TableHeader>
            <TableBody>
              {escalationRules.map((rule) => {
                const name = `${rule.subject === "APPROVAL" ? "Approvals" : "Late tasks"}, ${rule.departmentName ?? "every department"}`;
                return (
                  <TableRow key={rule.id}>
                    <TableCell>
                      {rule.subject === "APPROVAL" ? "Approvals still waiting" : "Late tasks"}{" "}
                      {!rule.active && <StatusBadge status="INACTIVE" label="Off" />}
                    </TableCell>
                    <TableCell>{rule.departmentName ?? "Every department, unless it has its own"}</TableCell>
                    <TableCell>{hoursLabel(rule.afterHours)}</TableCell>
                    <TableCell>{rule.againAfterHours == null ? "Never" : `After ${hoursLabel(rule.againAfterHours)} unseen`}</TableCell>
                    <TableCell>{rule.escalations}</TableCell>
                    <TableCell>
                      <Button size="sm" variant="outline" aria-label={`Change ${name}`} onClick={() => setEditing({ kind: "escalation", rule })}>
                        Change
                      </Button>
                    </TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        )}
      </Section>
      {editing?.kind === "approval" && <ApprovalRuleDialog rule={editing.rule} onClose={() => setEditing(null)} />}
      {editing?.kind === "escalation" && <EscalationRuleDialog rule={editing.rule} onClose={() => setEditing(null)} />}
    </div>
  );
}
