"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { TicketArticles } from "@/components/platform/knowledge-base-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import {
  clockState,
  describeTicketActivity,
  PRIORITY_LABEL,
  PRIORITY_OPTIONS,
  SEVERITY_LABEL,
  SEVERITY_OPTIONS,
  TICKET_STATUS_LABEL,
  TONE_CLASS,
} from "@/lib/support";
import { scoreBadge, scoreText } from "@/lib/ticket-rating";
import type { SupportActivity, SupportAssignee, SupportDeskTicket, TicketNote, TicketRating } from "@/lib/types";

const NOTE_FIELDS: FieldDef[] = [{ name: "body", label: "Internal note", type: "textarea", required: true }];
const REPLY_FIELDS: FieldDef[] = [{ name: "body", label: "Reply to the customer", type: "textarea", required: true }];
const time = (value: string) =>
  new Date(value).toLocaleString("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Kolkata" });

function Clock({ label, state }: { label: string; state: ReturnType<typeof clockState> }) {
  return (
    <div>
      <p className="text-xs text-muted-foreground">{label}</p>
      <span className={`mt-1 inline-block rounded-full px-2 py-0.5 text-xs ${TONE_CLASS[state.tone]}`}>{state.text}</span>
    </div>
  );
}

function useFailure() {
  const [failure, setFailure] = useState("");
  const attempt = async (work: () => Promise<unknown>) => {
    setFailure("");
    try {
      await work();
    } catch (cause) {
      setFailure(cause instanceof Error ? cause.message : "Something went wrong.");
    }
  };
  return { failure, attempt };
}

function Triage({ ticket }: { ticket: SupportDeskTicket }) {
  const refresh = useRefresh();
  const [editing, setEditing] = useState(false);
  const { data: categories = [] } = useQuery({
    queryKey: ["/control-center/support/categories"],
    queryFn: () => api.get<{ code: string; name: string }[]>("/control-center/support/categories"),
    enabled: editing,
  });
  const work = usePermission("PLATFORM_SUPPORT_WORK") && ticket.status !== "CLOSED";
  return (
    <Section title="Triage" action={work ? <Button size="sm" variant="outline" onClick={() => setEditing(true)}>Triage</Button> : undefined}>
      <Details
        items={[
          ["Category", ticket.categoryName],
          ["Priority", PRIORITY_LABEL[ticket.priority]],
          ["Severity", SEVERITY_LABEL[ticket.severity]],
          ["Triaged", ticket.triaged ? "Yes" : "Not yet"],
        ]}
      />
      {editing && categories.length > 0 && (
        <RecordDialog
          title={`Triage ${ticket.number}`}
          fields={[
            { name: "category", label: "Category", type: "select", required: true, options: categories.map((c) => ({ value: c.code, label: c.name })) },
            { name: "priority", label: "Priority", type: "select", required: true, options: PRIORITY_OPTIONS },
            { name: "severity", label: "Severity", type: "select", required: true, options: SEVERITY_OPTIONS },
          ]}
          record={{ category: ticket.category, priority: ticket.priority, severity: ticket.severity }}
          onClose={() => setEditing(false)}
          onSubmit={async (values) => {
            await api.put(`/control-center/support/tickets/${ticket.id}/triage`, { ...values, version: ticket.detailsVersion });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

function Assignment({ ticket }: { ticket: SupportDeskTicket }) {
  const refresh = useRefresh();
  const { failure, attempt } = useFailure();
  const work = usePermission("PLATFORM_SUPPORT_WORK") && ticket.status !== "CLOSED";
  const lead = usePermission("CC_TICKET_ASSIGN");
  const { data: people = [] } = useQuery({
    queryKey: ["/control-center/support/assignees"],
    queryFn: () => api.get<SupportAssignee[]>("/control-center/support/assignees"),
    enabled: work,
  });
  const me = people.find((person) => person.me);
  const assign = (employeeId: string | null) =>
    attempt(async () => {
      await api.put(`/control-center/support/tickets/${ticket.id}/assignee`, { employeeId });
      await refresh();
    });
  return (
    <Section title="Who has it">
      <p className="text-sm">{ticket.assigneeName ?? "Nobody has this ticket."}</p>
      {work && (
        <div className="mt-3 flex flex-wrap items-end gap-2">
          {me && !ticket.assigneeId && <Button size="sm" onClick={() => assign(me.id)}>Take it</Button>}
          {me && ticket.assigneeId === me.id && (
            <Button size="sm" variant="outline" onClick={() => assign(null)}>Give it up</Button>
          )}
          {lead && (
            <div className="space-y-1.5">
              <Label htmlFor="ticket-assignee">Give it to</Label>
              <select
                id="ticket-assignee"
                className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
                value={ticket.assigneeId ?? ""}
                onChange={(event) => assign(event.target.value || null)}
              >
                <option value="">Nobody</option>
                {people.map((person) => (
                  <option key={person.id} value={person.id}>
                    {person.fullName} ({person.openTickets} open)
                  </option>
                ))}
              </select>
            </div>
          )}
        </div>
      )}
      {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
    </Section>
  );
}

function Conversation({ ticket }: { ticket: SupportDeskTicket }) {
  const refresh = useRefresh();
  const manage = usePermission("PLATFORM_SUPPORT_WORK");
  const { failure, attempt } = useFailure();
  const [adding, setAdding] = useState<"note" | "reply" | null>(null);
  const path = `/platform/support/tickets/${ticket.id}`;
  const { data, error } = useQuery({ queryKey: [`${path}/notes`], queryFn: () => api.get<TicketNote[]>(`${path}/notes`) });
  const closed = ticket.status === "CLOSED";
  return (
    <Section title="Conversation">
      <p className="mb-3 text-sm text-muted-foreground">
        {ticket.raisedByCustomer
          ? "Raised by the customer. They see their own messages and your replies, never your internal notes."
          : "Opened by support. Notes are private to operators."}
      </p>
      {manage && !closed && (
        <div className="mb-3 space-y-1.5">
          <Label htmlFor="ticket-status">Status</Label>
          <select
            id="ticket-status"
            className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
            value={ticket.status}
            onChange={(event) =>
              attempt(async () => {
                await api.put(`${path}/status`, { status: event.target.value, version: ticket.version });
                await refresh();
              })
            }
          >
            {Object.entries(TICKET_STATUS_LABEL).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
      )}
      {failure && <p role="alert" className="mb-2 text-sm text-destructive">{failure}</p>}
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul className="space-y-3">
          {data.map((note) => (
            <li key={note.id} className="rounded-md border p-2 text-sm">
              <p className="text-muted-foreground">
                {note.author}, {time(note.createdAt)}
                {ticket.raisedByCustomer && (note.shared ? " · seen by the customer" : " · internal")}
              </p>
              <p className="whitespace-pre-wrap">{note.body}</p>
            </li>
          ))}
        </ul>
      )}
      {manage && !closed && (
        <div className="mt-3 flex flex-wrap gap-2">
          {ticket.raisedByCustomer && <Button onClick={() => setAdding("reply")}>Reply to customer</Button>}
          <Button variant="outline" onClick={() => setAdding("note")}>Add note</Button>
        </div>
      )}
      {adding && (
        <RecordDialog
          title={adding === "reply" ? "Reply to the customer" : "Add internal note"}
          fields={adding === "reply" ? REPLY_FIELDS : NOTE_FIELDS}
          onClose={() => setAdding(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/notes`, { ...values, toCustomer: adding === "reply" });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

function History({ id }: { id: string }) {
  const path = `/control-center/support/tickets/${id}/activity`;
  const { data = [] } = useQuery({ queryKey: [path], queryFn: () => api.get<SupportActivity[]>(path) });
  if (data.length === 0) return null;
  return (
    <Section title="History">
      <ul className="space-y-1 text-sm">
        {data.map((entry, index) => (
          <li key={index}>
            <span className="text-muted-foreground">{time(entry.createdAt)}</span>{" "}
            {describeTicketActivity(entry.kind, entry.detail)}
            {entry.actor && <span className="text-muted-foreground">, by {entry.actor}</span>}
          </li>
        ))}
      </ul>
    </Section>
  );
}

/** What the customer thought once it was resolved, if they said. */
function CustomerRating({ ticketId }: { ticketId: string }) {
  const path = `/control-center/support/tickets/${ticketId}/rating`;
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<TicketRating | null>(path) });
  if (!data) return null;
  return (
    <Section title="Customer's rating">
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <StatusBadge status={scoreBadge(data.score)} label={scoreText(data.score)} />
        <span className="text-muted-foreground">
          {data.ratedBy}, {time(data.changedAt)}
        </span>
      </div>
      {data.comment && <p className="mt-2 text-sm whitespace-pre-wrap">{data.comment}</p>}
    </Section>
  );
}

/** One ticket as support sees it: what the customer asked, and everything support keeps beside it. */
export default function SupportTicketPage() {
  const { ticketId } = useParams<{ ticketId: string }>();
  const path = `/control-center/support/tickets/${ticketId}`;
  const { data: ticket, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SupportDeskTicket>(path) });
  if (!ticket) return <QueryState error={error} />;
  const sla = ticket.sla;
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={ticket.subject} subtitle={`${ticket.number} · ${ticket.organisation} · opened ${time(ticket.createdAt)} by ${ticket.openedBy}`}>
        <StatusBadge status={ticket.status} label={TICKET_STATUS_LABEL[ticket.status]} />
      </PageHeader>
      <Section title="Service level" action={<RecordLink href={`/platform/organisations/${ticket.tenantId}`}>Open organisation</RecordLink>}>
        <div className="flex flex-wrap gap-6">
          <Clock label="First response" state={clockState(sla.firstResponseDue, sla.firstRespondedAt, sla.firstResponseBreached, false)} />
          <Clock label="Resolution" state={clockState(sla.resolutionDue, sla.resolvedAt, sla.resolutionBreached, sla.paused)} />
        </div>
        <p className="mt-3 text-xs text-muted-foreground">
          Counted in support&apos;s working hours, India time. The resolution clock stops while the ticket waits for the customer.
        </p>
      </Section>
      <div className="grid gap-6 md:grid-cols-2">
        <Triage ticket={ticket} />
        <Assignment ticket={ticket} />
      </div>
      <CustomerRating ticketId={ticket.id} />
      <Conversation ticket={ticket} />
      <TicketArticles
        ticketId={ticket.id}
        replyPath={`/platform/support/tickets/${ticket.id}`}
        mayReply={ticket.raisedByCustomer && ticket.status !== "CLOSED"}
      />
      <History id={ticket.id} />
    </div>
  );
}
