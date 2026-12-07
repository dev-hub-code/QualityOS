"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useRef, useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { FormError } from "@/components/forms/field";
import {
  EditTaskDialog,
  MoveDialog,
  type MoveTarget,
  PeoplePicker,
} from "@/components/platform/task-parts";
import {
  Details,
  PageHeader,
  QueryState,
  Section,
  StatusBadge,
  useAction,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { formatDateTime, today } from "@/lib/dates";
import type {
  EscalationNote,
  PendingMove,
  Task,
  TaskActivity,
  TaskComment,
  TaskFile,
} from "@/lib/types";
import {
  describeActivity,
  nextStateNeeds,
  overdue,
  PRIORITY_LABEL,
} from "@/lib/work";

function Comments({ task }: { task: Task }) {
  const path = `/control-center/tasks/${task.id}/comments`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<TaskComment[]>(path),
  });
  const [body, setBody] = useState("");
  const { run, pending, message } = useAction();
  return (
    <Section title="Comments">
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ol aria-label="Comments" className="space-y-3 text-sm">
          {data.length === 0 && (
            <li className="text-muted-foreground">No comments yet.</li>
          )}
          {data.map((comment) => (
            <li key={comment.id}>
              <div className="text-muted-foreground">
                {comment.author}, {formatDateTime(comment.createdAt)}
              </div>
              <p className="whitespace-pre-wrap">{comment.body}</p>
            </li>
          ))}
        </ol>
      )}
      {task.access !== "VIEW" && (
        <form
          className="mt-4 space-y-2"
          onSubmit={(event) => {
            event.preventDefault();
            if (body.trim())
              run(() => api.post(path, { body }).then(() => setBody("")));
          }}
        >
          <FormError message={message} />
          <Label htmlFor="comment">Add a comment</Label>
          <textarea
            id="comment"
            className="w-full rounded-xl border border-input bg-white/70 px-2 py-1.5 text-sm"
            rows={3}
            value={body}
            onChange={(event) => setBody(event.target.value)}
          />
          <Button type="submit" disabled={pending || !body.trim()}>
            Comment
          </Button>
        </form>
      )}
    </Section>
  );
}

function Files({ task }: { task: Task }) {
  const path = `/control-center/tasks/${task.id}/files`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<TaskFile[]>(path),
  });
  const input = useRef<HTMLInputElement>(null);
  const { run, pending, message } = useAction();
  return (
    <Section title="Files">
      <FormError message={message} />
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul className="divide-y text-sm">
          {data.length === 0 && (
            <li className="py-2 text-muted-foreground">No files yet.</li>
          )}
          {data.map((file) => (
            <li
              key={file.id}
              className="flex flex-wrap items-center gap-3 py-2"
            >
              <a
                className="font-medium text-primary hover:underline"
                href={`/api/v1/control-center/task-files/${file.id}`}
              >
                {file.fileName}
              </a>
              <span className="text-muted-foreground">
                {Math.ceil(file.sizeBytes / 1024)} KB, {file.uploadedBy},{" "}
                {formatDateTime(file.uploadedAt)}
              </span>
              {file.removable && (
                <Button
                  variant="ghost"
                  size="sm"
                  className="ml-auto"
                  onClick={() =>
                    run(() =>
                      api.delete(`/control-center/task-files/${file.id}`),
                    )
                  }
                >
                  Remove {file.fileName}
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      {task.access !== "VIEW" && (
        <Input
          ref={input}
          className="mt-3"
          type="file"
          aria-label="Add a file"
          disabled={pending}
          onChange={(event) => {
            const file = event.target.files?.[0];
            if (!file) return;
            const form = new FormData();
            form.set("file", file);
            run(() =>
              api
                .upload(path, form)
                .finally(() => input.current && (input.current.value = "")),
            );
          }}
        />
      )}
    </Section>
  );
}

function History({ task }: { task: Task }) {
  const path = `/control-center/tasks/${task.id}/activity`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<TaskActivity[]>(path),
  });
  if (!data) return <QueryState error={error} />;
  return (
    <ol aria-label="History" className="space-y-3 border-l pl-4 text-sm">
      {[...data].reverse().map((entry) => (
        <li key={entry.id}>
          <div className="text-muted-foreground">
            {entry.actor}, {formatDateTime(entry.occurredAt)}
          </div>
          {describeActivity(entry).map((line) => (
            <div key={line}>{line}</div>
          ))}
        </li>
      ))}
    </ol>
  );
}

function Escalations({ task }: { task: Task }) {
  const path = `/control-center/tasks/${task.id}/escalations`;
  const { data = [] } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<EscalationNote[]>(path),
  });
  if (data.length === 0) return null;
  return (
    <Section title="Escalations">
      <ul aria-label="Escalations" className="space-y-1 text-sm">
        {data.map((escalation) => (
          <li key={escalation.escalatedAt}>
            Late, so escalated to{" "}
            {escalation.escalatedTo ?? "nobody (no manager or department head)"}
            , {formatDateTime(escalation.escalatedAt)}
            {escalation.acknowledgedAt &&
              `, seen ${formatDateTime(escalation.acknowledgedAt)}`}
          </li>
        ))}
      </ul>
    </Section>
  );
}

/** A move waiting for approval: where to, who asked, and, for them, a way to withdraw it. */
function Waiting({ pending }: { pending: PendingMove }) {
  const refresh = useRefresh();
  const [withdrawing, setWithdrawing] = useState(false);
  return (
    <div
      role="status"
      className="flex flex-wrap items-center gap-2 rounded-xl border bg-muted/40 p-3 text-sm"
    >
      <span>
        Waiting for approval to move to <strong>{pending.stateName}</strong>,
        asked by {pending.requestedBy} {formatDateTime(pending.requestedAt)} (
        <Link
          className="underline"
          href={`/platform/approvals/${pending.requestId}`}
        >
          {pending.requestNumber}
        </Link>
        ). It makes no other move until that is decided.
      </span>
      {pending.mine && (
        <Button
          variant="outline"
          size="sm"
          onClick={() => setWithdrawing(true)}
        >
          Withdraw the request
        </Button>
      )}
      {withdrawing && (
        <RecordDialog
          title={`Withdraw ${pending.requestNumber}`}
          fields={[{ name: "note", label: "Why (optional)", type: "textarea" }]}
          onClose={() => setWithdrawing(false)}
          onSubmit={async (values) => {
            await api.post(
              `/control-center/approvals/${pending.requestId}/withdraw`,
              values,
            );
            await refresh();
          }}
        />
      )}
    </div>
  );
}

function Assign({ task, onClose }: { task: Task; onClose: () => void }) {
  const refresh = useRefresh();
  const [people, setPeople] = useState(
    task.assignees.map(({ id, name }) => ({ id, name })),
  );
  return (
    <RecordDialog
      title={`Who has ${task.number}`}
      fields={[]}
      extra={<PeoplePicker chosen={people} onChange={setPeople} />}
      onClose={onClose}
      onSubmit={async () => {
        await api.put(`/control-center/tasks/${task.id}/assignees`, {
          version: task.version,
          assigneeIds: people.map(({ id }) => id),
        });
        await refresh();
      }}
    />
  );
}

export default function TaskPage() {
  const { taskId } = useParams<{ taskId: string }>();
  const path = `/control-center/tasks/${taskId}`;
  const { data: task, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<Task>(path),
  });
  const refresh = useRefresh();
  const [dialog, setDialog] = useState<"change" | "assign" | null>(null);
  const [moving, setMoving] = useState<MoveTarget | null>(null);
  if (!task) return <QueryState error={error} />;
  const works = task.access !== "VIEW";
  const late = overdue(task.dueOn, task.stateCategory, today());
  return (
    <div className="space-y-6">
      <PageHeader
        title={task.title}
        subtitle={
          <>
            {task.number}{" "}
            <StatusBadge status={task.stateCategory} label={task.stateName} />
          </>
        }
      >
        {task.mayAssign && (
          <Button variant="outline" onClick={() => setDialog("assign")}>
            Assign
          </Button>
        )}
        {works && <Button onClick={() => setDialog("change")}>Change</Button>}
      </PageHeader>
      {task.pendingMove && <Waiting pending={task.pendingMove} />}
      {works && !task.pendingMove && task.nextStates.length > 0 && (
        <div
          className="flex flex-wrap items-center gap-2"
          role="group"
          aria-label="Move to"
        >
          <span className="text-sm text-muted-foreground">Move to</span>
          {task.nextStates.map((state) => {
            const needs = nextStateNeeds(state);
            return (
              <Button
                key={state.id}
                variant="outline"
                size="sm"
                disabled={!state.allowed}
                title={
                  !state.allowed
                    ? `Needs ${state.permission}, which your roles do not give you here`
                    : needs.length
                      ? needs.join(", ")
                      : undefined
                }
                onClick={() => setMoving(state)}
              >
                {state.name}
                {state.approvalRule && " (needs approval)"}
              </Button>
            );
          })}
        </div>
      )}
      <Section title="Details">
        <Details
          items={[
            ["Priority", PRIORITY_LABEL[task.priority]],
            [
              "Due",
              task.dueOn
                ? `${formatDate(task.dueOn)}${late ? " (late)" : ""}`
                : "—",
            ],
            [
              "With",
              task.assignees.map(({ name }) => name).join(", ") || "Nobody",
            ],
            ["Department", task.departmentName ?? "—"],
            ["Team", task.teamName ?? "—"],
            ["Workflow", task.workflowName],
            [
              "Started by",
              `${task.createdByName}, ${formatDateTime(task.createdAt)}`,
            ],
            ...(task.closedAt
              ? [
                  ["Finished", formatDateTime(task.closedAt)] as [
                    string,
                    string,
                  ],
                ]
              : []),
          ]}
        />
        {task.description && (
          <p className="mt-4 whitespace-pre-wrap text-sm">{task.description}</p>
        )}
      </Section>
      <Escalations task={task} />
      <Comments task={task} />
      <Files task={task} />
      <Section title="History">
        <History task={task} />
      </Section>
      {dialog === "change" && (
        <EditTaskDialog
          task={task}
          onClose={() => setDialog(null)}
          onSaved={refresh}
        />
      )}
      {dialog === "assign" && (
        <Assign task={task} onClose={() => setDialog(null)} />
      )}
      {moving && (
        <MoveDialog
          taskId={task.id}
          version={task.version}
          target={moving}
          onClose={() => setMoving(null)}
        />
      )}
    </div>
  );
}
