"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useState } from "react";
import { DataTable } from "@/components/records/data-table";
import { PageHeader, RecordLink, useAction } from "@/components/records/parts";
import { FormError } from "@/components/forms/field";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { escalationHref } from "@/lib/decisions";
import type { Escalation } from "@/lib/types";

const SELECT_CLASS = "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

function columns(acknowledge: (id: string) => void): ColumnDef<Escalation>[] {
  return [
    {
      header: "What",
      cell: ({ row: { original } }) => (
        <>
          <RecordLink href={escalationHref(original)}>{original.title}</RecordLink>
          <div className="text-xs text-muted-foreground">
            {original.subject === "APPROVAL" ? "Approval" : "Late task"} {original.number}
          </div>
        </>
      ),
    },
    { header: "Waiting on", accessorFn: ({ waitingOnName }) => waitingOnName ?? "Nobody has it" },
    { header: "Escalated to", accessorFn: ({ escalatedToName }) => escalatedToName ?? "Nobody to escalate to" },
    { header: "When", accessorFn: ({ escalatedAt }) => formatDateTime(escalatedAt) },
    {
      header: "Seen",
      cell: ({ row: { original } }) =>
        original.acknowledgedAt ? (
          `${original.acknowledgedByName}, ${formatDateTime(original.acknowledgedAt)}`
        ) : original.mayAcknowledge ? (
          <Button size="sm" variant="outline" onClick={() => acknowledge(original.id)}>
            Mark seen
          </Button>
        ) : (
          "Not yet"
        ),
    },
  ];
}

/** What has waited too long and come to the reader, and for whoever manages the rules, everything that has. */
export default function EscalationsPage() {
  const everyone = usePermission("CC_DECISION_RULE_MANAGE");
  const [view, setView] = useState("MINE");
  const [open, setOpen] = useState(true);
  const { run, message } = useAction();
  const filter = new URLSearchParams({ view, open: String(open) }).toString();
  return (
    <div className="space-y-6">
      <PageHeader
        title="Escalations"
        subtitle="Approvals that waited, and tasks that are late, past their rule's time. Each goes to the person's manager, or the department's head."
      />
      <div className="flex flex-wrap items-end gap-4">
        {everyone && (
          <div className="space-y-1.5">
            <Label htmlFor="escalation-view">Show</Label>
            <select id="escalation-view" className={SELECT_CLASS} value={view} onChange={(event) => setView(event.target.value)}>
              <option value="MINE">Escalated to me</option>
              <option value="ALL">Every escalation</option>
            </select>
          </div>
        )}
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={open} onChange={(event) => setOpen(event.target.checked)} />
          Only those not yet seen
        </label>
      </div>
      <FormError message={message} />
      <DataTable
        path="/control-center/escalations"
        columns={columns((id) => run(() => api.post(`/control-center/escalations/${id}/acknowledge`)))}
        emptyMessage="Nothing has been escalated here."
        filter={filter}
      />
    </div>
  );
}
