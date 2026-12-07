"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { NewTaskDialog } from "@/components/platform/task-parts";
import { PageHeader, QueryState, RecordLink, Section, StatusBadge } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { useMe, usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { today } from "@/lib/dates";
import { progress } from "@/lib/decisions";
import type { ApprovalEntry, TaskEntry } from "@/lib/types";
import { overdue, PRIORITY_LABEL } from "@/lib/work";

function TaskList({ view, empty }: { view: "MINE" | "CREATED"; empty: string }) {
  const path = `/control-center/tasks?view=${view}&category=UNFINISHED&size=100`;
  const { data, error } = useQuery({
    queryKey: ["/control-center/tasks", path],
    queryFn: () => api.get<PageResponse<TaskEntry>>(path),
  });
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0) return <p className="text-sm text-muted-foreground">{empty}</p>;
  const day = today();
  return (
    <ul className="divide-y">
      {data.items.map((task) => (
        <li key={task.id} className="flex flex-wrap items-center gap-x-4 gap-y-1 py-2 text-sm">
          <RecordLink href={`/platform/tasks/${task.id}`}>{task.title}</RecordLink>
          <span className="text-xs text-muted-foreground">{task.number}</span>
          <StatusBadge status={task.stateCategory} label={task.stateName} />
          <span>{PRIORITY_LABEL[task.priority]}</span>
          {task.dueOn && (
            <span className={overdue(task.dueOn, task.stateCategory, day) ? "font-medium text-destructive" : "text-muted-foreground"}>
              Due {formatDate(task.dueOn)}
              {overdue(task.dueOn, task.stateCategory, day) && " (late)"}
            </span>
          )}
          {view === "CREATED" && <span className="text-muted-foreground">With {task.assignees.join(", ") || "nobody"}</span>}
        </li>
      ))}
    </ul>
  );
}

function ToDecide() {
  const path = "/control-center/approvals?view=DECIDE&status=PENDING&size=100";
  const { data, error } = useQuery({
    queryKey: ["/control-center/approvals", path],
    queryFn: () => api.get<PageResponse<ApprovalEntry>>(path),
  });
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0) return <p className="text-sm text-muted-foreground">Nothing is waiting for your decision.</p>;
  return (
    <ul className="divide-y">
      {data.items.map((approval) => (
        <li key={approval.id} className="flex flex-wrap items-center gap-x-4 gap-y-1 py-2 text-sm">
          <RecordLink href={`/platform/approvals/${approval.id}`}>{approval.title}</RecordLink>
          <span className="text-xs text-muted-foreground">{approval.number}</span>
          <span className="text-muted-foreground">Asked by {approval.requestedByName}</span>
          <span>{progress(approval.status, approval.approvals, approval.approvalsNeeded)}</span>
        </li>
      ))}
    </ul>
  );
}

/** Each operator's own work. Needs no permission: it is only ever their own. */
export default function WorkspacePage() {
  const { data: me } = useMe();
  const creates = usePermission("CC_TASK_CREATE");
  const [adding, setAdding] = useState(false);
  return (
    <div className="space-y-6">
      <PageHeader title="My work" subtitle={me ? `Unfinished tasks with you, ${me.user.fullName}, and those you started.` : undefined}>
        {creates && <Button onClick={() => setAdding(true)}>New task</Button>}
      </PageHeader>
      <Section title="With me">
        <TaskList view="MINE" empty="Nothing with you. Tasks given to you appear here." />
      </Section>
      <Section title="Waiting for my decision">
        <ToDecide />
      </Section>
      <Section title="Started by me">
        <TaskList view="CREATED" empty="You have not started any unfinished tasks." />
      </Section>
      {adding && <NewTaskDialog onClose={() => setAdding(false)} />}
    </div>
  );
}
