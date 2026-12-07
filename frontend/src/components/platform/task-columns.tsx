"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { formatDate } from "@/components/billing/subscription-banner";
import { RecordLink, StatusBadge } from "@/components/records/parts";
import { today } from "@/lib/dates";
import type { TaskEntry } from "@/lib/types";
import { overdue, PRIORITY_LABEL } from "@/lib/work";

export const TASK_COLUMNS: ColumnDef<TaskEntry>[] = [
  {
    header: "Task",
    cell: ({ row: { original } }) => (
      <>
        <RecordLink href={`/platform/tasks/${original.id}`}>{original.title}</RecordLink>
        <div className="text-xs text-muted-foreground">{original.number}</div>
      </>
    ),
  },
  { header: "State", cell: ({ row: { original } }) => <StatusBadge status={original.stateCategory} label={original.stateName} /> },
  { header: "Priority", accessorFn: ({ priority }) => PRIORITY_LABEL[priority] },
  {
    header: "Due",
    cell: ({ row: { original } }) =>
      original.dueOn ? (
        <span className={overdue(original.dueOn, original.stateCategory, today()) ? "font-medium text-destructive" : undefined}>
          {formatDate(original.dueOn)}
          {overdue(original.dueOn, original.stateCategory, today()) && " (late)"}
        </span>
      ) : (
        "—"
      ),
  },
  { header: "With", accessorFn: ({ assignees }) => assignees.join(", ") || "Nobody" },
  {
    header: "Where",
    accessorFn: ({ departmentName, teamName }) => (teamName ? `${departmentName}: ${teamName}` : (departmentName ?? "—")),
  },
];
