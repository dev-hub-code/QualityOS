"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { PageHeader, QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { indiaToday } from "@/lib/hr";
import type { HrHoliday, LeaveType } from "@/lib/types";

const HR = "/control-center/hr";
const blank = (value: unknown) => (value === "" || value === undefined ? null : value);

function LeaveTypes() {
  const refresh = useRefresh();
  const [editing, setEditing] = useState<LeaveType | "new" | null>(null);
  const { data, error } = useQuery({ queryKey: [`${HR}/leave-types`], queryFn: () => api.get<LeaveType[]>(`${HR}/leave-types`) });
  return (
    <Section title="Leave types" action={<Button size="sm" onClick={() => setEditing("new")}>Add leave type</Button>}>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Leave</TableHead>
              <TableHead>Days a year</TableHead>
              <TableHead>Paid</TableHead>
              <TableHead>In use</TableHead>
              <TableHead />
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.map((type) => (
              <TableRow key={type.code}>
                <TableCell className="font-medium">{type.name}</TableCell>
                <TableCell>{type.annualDays ?? "No limit"}</TableCell>
                <TableCell>{type.paid ? "Yes" : "No"}</TableCell>
                <TableCell>{type.active ? "Yes" : "No"}</TableCell>
                <TableCell className="text-right">
                  <Button size="sm" variant="outline" onClick={() => setEditing(type)}>Change {type.name}</Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      <p className="mt-3 text-xs text-muted-foreground">Leave left empty has no limit, such as unpaid leave. A change applies to balances at once.</p>
      {editing && (
        <RecordDialog
          title={editing === "new" ? "Add leave type" : `Change ${editing.name}`}
          fields={[
            ...(editing === "new" ? [{ name: "code", label: "Code (capital letters)", required: true }] : []),
            { name: "name", label: "Name", required: true },
            { name: "annualDays", label: "Days a year (empty for no limit)", type: "decimal" },
            { name: "paid", label: "Paid", type: "checkbox" },
            ...(editing === "new" ? [] : [{ name: "active", label: "In use", type: "checkbox" as const }]),
            REASON_FIELD,
          ]}
          record={editing === "new" ? { paid: true } : { ...editing, annualDays: editing.annualDays === null ? "" : String(editing.annualDays) }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            const body = { ...values, annualDays: blank(values.annualDays), paid: !!values.paid };
            if (editing === "new") await api.post(`${HR}/leave-types`, body);
            else await api.put(`${HR}/leave-types/${editing.code}`, { ...body, active: !!values.active, version: editing.version });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

function Holidays() {
  const refresh = useRefresh();
  const [year, setYear] = useState(() => Number(indiaToday().slice(0, 4)));
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<HrHoliday | null>(null);
  const path = `${HR}/holidays?year=${year}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<HrHoliday[]>(path) });
  return (
    <Section
      title={`Holidays in ${year}`}
      action={
        <div className="flex gap-2">
          <Button size="sm" variant="outline" onClick={() => setYear(year - 1)}>{year - 1}</Button>
          <Button size="sm" variant="outline" onClick={() => setYear(year + 1)}>{year + 1}</Button>
          <Button size="sm" onClick={() => setAdding(true)}>Add holiday</Button>
        </div>
      }
    >
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul aria-label="Holidays" className="divide-y text-sm">
          {data.length === 0 && <li className="py-2 text-muted-foreground">None.</li>}
          {data.map((holiday) => (
            <li key={holiday.date} className="flex items-center gap-3 py-2">
              <span className="w-28 text-muted-foreground">{holiday.date}</span>
              <span className="flex-1">{holiday.name}</span>
              <Button size="sm" variant="ghost" onClick={() => setRemoving(holiday)}>Remove {holiday.name} on {holiday.date}</Button>
            </li>
          ))}
        </ul>
      )}
      <p className="mt-3 text-xs text-muted-foreground">Leave does not count holidays or weekends. These are the company&apos;s; support keeps its own.</p>
      {adding && (
        <RecordDialog
          title="Add holiday"
          fields={[{ name: "date", label: "Day", type: "date", required: true }, { name: "name", label: "Name", required: true }, REASON_FIELD]}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post(`${HR}/holidays`, values);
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
            await api.delete(`${HR}/holidays/${removing.date}?reason=${encodeURIComponent(String(values.reason))}`);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

export default function HrSettingsPage() {
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title="HR settings" subtitle="Leave types and the company's holidays. Changes ask for your password again and are audited." />
      <LeaveTypes />
      <Holidays />
    </div>
  );
}
