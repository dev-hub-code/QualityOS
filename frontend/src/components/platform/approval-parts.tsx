"use client";

import { useQuery } from "@tanstack/react-query";
import type { ColumnDef } from "@tanstack/react-table";
import { useRouter } from "next/navigation";
import { usePlaces } from "@/components/platform/task-parts";
import { RecordLink, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { APPROVAL_STATUS_LABEL, progress } from "@/lib/decisions";
import type { Approval, ApprovalEntry, ApprovalRule } from "@/lib/types";
import { fromPlaceValue, placeChoices } from "@/lib/work";

export const useApprovalRules = () =>
  useQuery({
    queryKey: ["/control-center/approval-rules"],
    queryFn: () => api.get<ApprovalRule[]>("/control-center/approval-rules"),
  });

export const APPROVAL_COLUMNS: ColumnDef<ApprovalEntry>[] = [
  {
    header: "Request",
    cell: ({ row: { original } }) => (
      <>
        <RecordLink href={`/platform/approvals/${original.id}`}>{original.title}</RecordLink>
        <div className="text-xs text-muted-foreground">
          {original.number}, {original.ruleName}
        </div>
      </>
    ),
  },
  {
    header: "Status",
    cell: ({ row: { original } }) => (
      <StatusBadge status={original.status} label={APPROVAL_STATUS_LABEL[original.status]} />
    ),
  },
  {
    header: "Progress",
    accessorFn: ({ status, approvals, approvalsNeeded }) => progress(status, approvals, approvalsNeeded),
  },
  { header: "Asked by", accessorKey: "requestedByName" },
  {
    header: "Where",
    accessorFn: ({ departmentName, teamName }) => (teamName ? `${departmentName}: ${teamName}` : (departmentName ?? "—")),
  },
  { header: "Asked", accessorFn: ({ createdAt }) => formatDateTime(createdAt) },
];

/** Asks for an approval under one of the active rules, and opens it. */
export function AskDialog({ onClose }: { onClose: () => void }) {
  const router = useRouter();
  const { data: rules } = useApprovalRules();
  const { data: places } = usePlaces();
  if (!rules || !places) return null;
  const offered = rules.filter(({ active, askedDirectly }) => active && askedDirectly);
  return (
    <RecordDialog
      title="Ask for approval"
      fields={[
        {
          name: "ruleId",
          label: "Rule",
          type: "select",
          required: true,
          options: offered.map((rule) => ({
            value: rule.id,
            label: rule.departmentName ? `${rule.name} (${rule.departmentName} only)` : rule.name,
          })),
        },
        { name: "title", label: "What needs approving", required: true },
        { name: "details", label: "Details", type: "textarea" },
        { name: "place", label: "Department and team", type: "select", options: placeChoices(places) },
      ]}
      record={{ ruleId: offered.find(({ code }) => code === "GENERAL")?.id }}
      extra={
        <p className="text-sm text-muted-foreground">
          Someone other than you decides it: whoever holds the permission the rule names, for this department.
        </p>
      }
      onClose={onClose}
      onSubmit={async ({ place, ...values }) => {
        const approval = await api.post<Approval>("/control-center/approvals", { ...values, ...fromPlaceValue(place) });
        router.push(`/platform/approvals/${approval.id}`);
      }}
    />
  );
}
