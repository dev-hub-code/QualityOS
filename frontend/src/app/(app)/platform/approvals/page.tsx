"use client";

import { useState } from "react";
import { APPROVAL_COLUMNS, AskDialog } from "@/components/platform/approval-parts";
import { DataTable } from "@/components/records/data-table";
import { PageHeader } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";

const SELECT_CLASS = "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

const VIEWS = [
  ["DECIDE", "Waiting for my decision"],
  ["MINE", "Asked by me"],
  ["ALL", "All I can see"],
] as const;

const STATUSES = [
  ["", "Any status"],
  ["PENDING", "Waiting"],
  ["APPROVED", "Approved"],
  ["REJECTED", "Rejected"],
  ["WITHDRAWN", "Withdrawn"],
] as const;

export default function ApprovalsPage() {
  const asks = usePermission("CC_APPROVAL_REQUEST");
  const [view, setView] = useState("DECIDE");
  const [status, setStatus] = useState("");
  const [asking, setAsking] = useState(false);
  const filter = new URLSearchParams(Object.entries({ view, status }).filter(([, value]) => value)).toString();
  return (
    <div className="space-y-6">
      <PageHeader title="Approvals" subtitle="Requests someone other than whoever asked must decide.">
        {asks && <Button onClick={() => setAsking(true)}>Ask for approval</Button>}
      </PageHeader>
      <div className="flex flex-wrap gap-4">
        <div className="space-y-1.5">
          <Label htmlFor="approval-view">Show</Label>
          <select id="approval-view" className={SELECT_CLASS} value={view} onChange={(event) => setView(event.target.value)}>
            {VIEWS.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="approval-status">Status</Label>
          <select
            id="approval-status"
            className={SELECT_CLASS}
            value={status}
            onChange={(event) => setStatus(event.target.value)}
          >
            {STATUSES.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
      </div>
      <DataTable
        path="/control-center/approvals"
        columns={APPROVAL_COLUMNS}
        searchLabel="Search requests"
        emptyMessage={view === "DECIDE" ? "Nothing is waiting for your decision." : "No requests here."}
        filter={filter}
      />
      {asking && <AskDialog onClose={() => setAsking(false)} />}
    </div>
  );
}
