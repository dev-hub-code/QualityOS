"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { PageHeader, QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import type { FieldDef } from "@/lib/record-form";
import { PRIORITY_LABEL, WEEKDAYS, workingTime } from "@/lib/support";
import { hoursLabel, optionalHours } from "@/lib/decisions";
import type { SlaPolicy, SupportHoliday, WorkingDay } from "@/lib/types";

const BASE = "/control-center/support";

function Policies({ manage }: { manage: boolean }) {
  const refresh = useRefresh();
  const [editing, setEditing] = useState<SlaPolicy | null>(null);
  const { data, error } = useQuery({ queryKey: [`${BASE}/sla-policies`], queryFn: () => api.get<SlaPolicy[]>(`${BASE}/sla-policies`) });
  if (!data) return <QueryState error={error} />;
  return (
    <Section title="Service levels">
      <p className="mb-3 text-sm text-muted-foreground">
        In working time, a working day being nine hours. A ticket keeps the targets it was given: a change applies to new tickets,
        and to tickets whose priority changes.
      </p>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Priority</TableHead>
            <TableHead>First response</TableHead>
            <TableHead>Resolution</TableHead>
            <TableHead>Warn at</TableHead>
            <TableHead>Escalate</TableHead>
            {manage && <TableHead className="text-right">Change</TableHead>}
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.map((policy) => (
            <TableRow key={policy.priority}>
              <TableCell className="font-medium">{PRIORITY_LABEL[policy.priority]}</TableCell>
              <TableCell>{workingTime(policy.firstResponseMinutes)}</TableCell>
              <TableCell>{workingTime(policy.resolutionMinutes)}</TableCell>
              <TableCell>{policy.warnPercent}% used</TableCell>
              <TableCell>
                {policy.escalateAfterMinutes == null
                  ? "Never"
                  : policy.escalateAfterMinutes === 0
                    ? "On a miss"
                    : `${workingTime(policy.escalateAfterMinutes)} after a miss`}
                {policy.escalateAfterMinutes != null && policy.escalateAgainHours != null && (
                  <div className="text-xs text-muted-foreground">A level up after {hoursLabel(policy.escalateAgainHours)} unseen</div>
                )}
              </TableCell>
              {manage && (
                <TableCell className="text-right">
                  <Button size="sm" variant="outline" aria-label={`Change ${PRIORITY_LABEL[policy.priority]}`} onClick={() => setEditing(policy)}>
                    Change
                  </Button>
                </TableCell>
              )}
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {editing && (
        <RecordDialog
          title={`${PRIORITY_LABEL[editing.priority]} priority`}
          fields={[
            { name: "firstResponseMinutes", label: "First response, in working minutes", type: "decimal", whole: true, required: true },
            { name: "resolutionMinutes", label: "Resolution, in working minutes", type: "decimal", whole: true, required: true },
            { name: "warnPercent", label: "Warn when this % of a target is used (50 to 95)", type: "decimal", whole: true, required: true },
            { name: "escalateAfterMinutes", label: "Escalate this many working minutes after a miss (0: at once, blank: never)", type: "decimal", whole: true },
            { name: "escalateAgainHours", label: "Escalate a level up when not seen within how many hours (blank: never)", type: "decimal", whole: true },
            REASON_FIELD,
          ]}
          record={{
            firstResponseMinutes: String(editing.firstResponseMinutes),
            resolutionMinutes: String(editing.resolutionMinutes),
            warnPercent: String(editing.warnPercent),
            escalateAfterMinutes: editing.escalateAfterMinutes == null ? "" : String(editing.escalateAfterMinutes),
            escalateAgainHours: editing.escalateAgainHours == null ? "" : String(editing.escalateAgainHours),
          }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            await api.put(`${BASE}/sla-policies/${editing.priority}`, {
              ...values,
              firstResponseMinutes: Number(values.firstResponseMinutes),
              resolutionMinutes: Number(values.resolutionMinutes),
              warnPercent: Number(values.warnPercent),
              escalateAfterMinutes: optionalHours(values.escalateAfterMinutes),
              escalateAgainHours: optionalHours(values.escalateAgainHours),
              version: editing.version,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

const hhmm = (value: string) => value.slice(0, 5);

function Hours({ manage }: { manage: boolean }) {
  const refresh = useRefresh();
  const [editing, setEditing] = useState(false);
  const { data, error } = useQuery({ queryKey: [`${BASE}/hours`], queryFn: () => api.get<WorkingDay[]>(`${BASE}/hours`) });
  if (!data) return <QueryState error={error} />;
  const fields: FieldDef[] = WEEKDAYS.flatMap((name, index) => [
    { name: `worked${index + 1}`, label: `${name} is worked`, type: "checkbox" as const },
    { name: `opens${index + 1}`, label: `${name} opens`, type: "time" as const },
    { name: `closes${index + 1}`, label: `${name} closes`, type: "time" as const },
  ]);
  const record = Object.fromEntries(
    WEEKDAYS.flatMap((_, index) => {
      const day = data.find((entry) => entry.weekday === index + 1);
      return [
        [`worked${index + 1}`, Boolean(day)],
        [`opens${index + 1}`, day ? hhmm(day.opens) : "09:00"],
        [`closes${index + 1}`, day ? hhmm(day.closes) : "18:00"],
      ];
    }),
  );
  return (
    <Section title="Working hours" action={manage ? <Button size="sm" variant="outline" onClick={() => setEditing(true)}>Change hours</Button> : undefined}>
      <p className="mb-3 text-sm text-muted-foreground">India time. Clocks only run while support is working.</p>
      <ul className="space-y-1 text-sm">
        {WEEKDAYS.map((name, index) => {
          const day = data.find((entry) => entry.weekday === index + 1);
          return (
            <li key={name}>
              <span className="inline-block w-28 font-medium">{name}</span>
              {day ? `${hhmm(day.opens)} to ${hhmm(day.closes)}` : <span className="text-muted-foreground">Not worked</span>}
            </li>
          );
        })}
      </ul>
      {editing && (
        <RecordDialog
          title="Working hours"
          fields={[...fields, REASON_FIELD]}
          record={record}
          onClose={() => setEditing(false)}
          onSubmit={async (values) => {
            const days = WEEKDAYS.map((_, index) => index + 1)
              .filter((weekday) => values[`worked${weekday}`])
              .map((weekday) => ({ weekday, opens: values[`opens${weekday}`], closes: values[`closes${weekday}`] }));
            await api.put(`${BASE}/hours`, { days, reason: values.reason });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

function Holidays({ manage }: { manage: boolean }) {
  const refresh = useRefresh();
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<SupportHoliday | null>(null);
  const { data, error } = useQuery({ queryKey: [`${BASE}/holidays`], queryFn: () => api.get<SupportHoliday[]>(`${BASE}/holidays`) });
  if (!data) return <QueryState error={error} />;
  return (
    <Section title="Holidays" action={manage ? <Button size="sm" variant="outline" onClick={() => setAdding(true)}>Add holiday</Button> : undefined}>
      <p className="mb-3 text-sm text-muted-foreground">
        Clocks do not run on these days. A change applies to clocks from then on; due times already set do not move.
      </p>
      {data.length === 0 ? (
        <p className="text-sm text-muted-foreground">None.</p>
      ) : (
        <ul aria-label="Holidays" className="divide-y text-sm">
          {data.map((holiday) => (
            <li key={holiday.date} className="flex items-center justify-between gap-2 py-1.5">
              <span>
                <span className="inline-block w-32">
                  {new Date(`${holiday.date}T00:00:00`).toLocaleDateString("en-IN", { dateStyle: "medium" })}
                </span>
                {holiday.name}
              </span>
              {manage && (
                <Button size="sm" variant="ghost" aria-label={`Remove ${holiday.name} on ${holiday.date}`} onClick={() => setRemoving(holiday)}>
                  Remove
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      {adding && (
        <RecordDialog
          title="Add holiday"
          fields={[
            { name: "date", label: "Day", type: "date", required: true },
            { name: "name", label: "Name", required: true },
            REASON_FIELD,
          ]}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post(`${BASE}/holidays`, values);
            await refresh();
          }}
        />
      )}
      {removing && (
        <RecordDialog
          title={`Remove ${removing.name}`}
          fields={[REASON_FIELD]}
          onClose={() => setRemoving(null)}
          onSubmit={async (values) => {
            await api.delete(`${BASE}/holidays/${removing.date}?reason=${encodeURIComponent(String(values.reason))}`);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

/** How the support desk is timed: targets for each priority, the working week and the days off. */
export default function SupportSettingsPage() {
  const manage = usePermission("CC_SLA_MANAGE");
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title="Support settings" subtitle="Service levels, working hours and holidays. Changes need your password again and a reason, and are audited." />
      <Policies manage={manage} />
      <Hours manage={manage} />
      <Holidays manage={manage} />
    </div>
  );
}
