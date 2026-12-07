"use client";

import { useQuery } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useFailure } from "@/components/platform/sales-parts";
import { Details, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import {
  ATTENDANCE_LABEL,
  ATTENDANCE_TONE,
  DOCUMENT_KIND_LABEL,
  DOCUMENT_KIND_OPTIONS,
  indiaToday,
  LEAVE_STATUS_LABEL,
  leaveSpan,
  shiftMonth,
  worked,
} from "@/lib/hr";
import type { FieldDef } from "@/lib/record-form";
import type { AttendanceDay, HrDocument, HrRecord, HrRole, LeaveBalance, LeaveRequestEntry, LeaveType } from "@/lib/types";

const HR = "/control-center/hr";
const clock = (value: string | null) =>
  value ? new Date(value).toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Kolkata" }) : "";
const nullable = (values: Record<string, unknown>) =>
  Object.fromEntries(Object.entries(values).map(([key, value]) => [key, value === "" ? null : value]));

// Leave ---------------------------------------------------------------------------------------------------------------

export function Balances({ employeeId, year }: { employeeId?: string; year: number }) {
  const path = `${HR}/leave/balances?year=${year}${employeeId ? `&employeeId=${employeeId}` : ""}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<LeaveBalance[]>(path) });
  if (!data) return <QueryState error={error} />;
  return (
    <div className="overflow-x-auto">
      <Table aria-label="Leave balances">
        <TableHeader>
          <TableRow>
            <TableHead>Leave</TableHead>
            <TableHead>A year</TableHead>
            <TableHead>Taken</TableHead>
            <TableHead>Waiting</TableHead>
            <TableHead>Left</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.map((balance) => (
            <TableRow key={balance.leaveType}>
              <TableCell className="font-medium">{balance.name}</TableCell>
              <TableCell>
                {balance.entitled === null ? "No limit" : balance.entitled + balance.adjusted}
                {balance.adjusted !== 0 && <span className="ml-1 text-xs text-muted-foreground">(adjusted {balance.adjusted > 0 ? "+" : ""}{balance.adjusted})</span>}
              </TableCell>
              <TableCell>{balance.taken}</TableCell>
              <TableCell>{balance.pending}</TableCell>
              <TableCell>{balance.remaining ?? "—"}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

export function AskLeaveDialog({ onClose }: { onClose: () => void }) {
  const refresh = useRefresh();
  const { data: types = [] } = useQuery({ queryKey: [`${HR}/leave-types`], queryFn: () => api.get<LeaveType[]>(`${HR}/leave-types`) });
  if (types.length === 0) return null;
  const fields: FieldDef[] = [
    {
      name: "leaveType",
      label: "Leave",
      type: "select",
      required: true,
      options: types.filter((type) => type.active).map((type) => ({ value: type.code, label: type.name })),
    },
    { name: "startsOn", label: "From", type: "date", required: true },
    { name: "endsOn", label: "To", type: "date", required: true },
    { name: "halfDay", label: "Half a day (one day only)", type: "checkbox" },
    { name: "reason", label: "Reason", type: "textarea" },
  ];
  return (
    <RecordDialog
      title="Ask for leave"
      fields={fields}
      record={{ leaveType: types.find((type) => type.active)?.code }}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post(`${HR}/leave`, nullable(values));
        await refresh();
      }}
    />
  );
}

/** Leave requests, with what the caller may do to each. */
export function LeaveList({ view, employeeId, status }: { view: string; employeeId?: string; status?: string }) {
  const refresh = useRefresh();
  const { failure, attempt } = useFailure();
  const [acting, setActing] = useState<{ request: LeaveRequestEntry; action: "APPROVED" | "REJECTED" | "CANCEL" } | null>(null);
  const params = new URLSearchParams({ view, size: "50", ...(employeeId && { employeeId }), ...(status && { status }) });
  const path = `${HR}/leave?${params}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<LeaveRequestEntry>>(path) });
  const today = indiaToday();
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0) return <p className="text-sm text-muted-foreground">No leave requests.</p>;
  const mine = view === "MINE";
  return (
    <>
      {failure && <p role="alert" className="mb-2 text-sm text-destructive">{failure}</p>}
      <ul className="divide-y text-sm">
        {data.items.map((request) => {
          const cancellable =
            ["PENDING", "APPROVED"].includes(request.status) && (!mine || request.status === "PENDING" || request.startsOn > today);
          return (
            <li key={request.id} className="flex flex-wrap items-center gap-3 py-2">
              <div className="min-w-56 flex-1">
                <p className="font-medium">
                  {!mine && `${request.employeeName}: `}
                  {request.leaveTypeName}, {leaveSpan(request.startsOn, request.endsOn, request.days)}
                </p>
                <p className="text-muted-foreground">
                  {request.number}
                  {request.reason && ` · ${request.reason}`}
                  {request.status === "PENDING" && ` · waiting for ${request.approverName ?? "HR"}`}
                  {request.decidedBy && request.status !== "PENDING" && ` · ${LEAVE_STATUS_LABEL[request.status].toLowerCase()} by ${request.decidedBy}`}
                  {request.decisionNote && `: ${request.decisionNote}`}
                </p>
              </div>
              <StatusBadge status={request.status} label={LEAVE_STATUS_LABEL[request.status]} />
              {request.decidable && (
                <>
                  <Button size="sm" onClick={() => attempt(async () => {
                    await api.post(`${HR}/leave/${request.id}/decision`, { version: request.version, decision: "APPROVED" });
                    await refresh();
                  })}>
                    Approve {request.number}
                  </Button>
                  <Button size="sm" variant="outline" onClick={() => setActing({ request, action: "REJECTED" })}>Refuse</Button>
                </>
              )}
              {cancellable && (mine || view === "ALL") && (
                <Button size="sm" variant="ghost" onClick={() =>
                  mine
                    ? attempt(async () => {
                        await api.post(`${HR}/leave/${request.id}/cancel`, { version: request.version });
                        await refresh();
                      })
                    : setActing({ request, action: "CANCEL" })
                }>
                  Cancel {request.number}
                </Button>
              )}
            </li>
          );
        })}
      </ul>
      {acting && (
        <RecordDialog
          title={acting.action === "CANCEL" ? `Cancel ${acting.request.number}` : `Refuse ${acting.request.number}`}
          fields={[{ name: "note", label: "Why", type: "textarea", required: true }]}
          onClose={() => setActing(null)}
          onSubmit={async (values) => {
            const { request, action } = acting;
            if (action === "CANCEL") await api.post(`${HR}/leave/${request.id}/cancel`, { version: request.version, ...values });
            else await api.post(`${HR}/leave/${request.id}/decision`, { version: request.version, decision: action, ...values });
            await refresh();
          }}
        />
      )}
    </>
  );
}

// Attendance -----------------------------------------------------------------------------------------------------------

/** A month, day by day. HR corrects a day of someone else's. */
export function AttendanceMonth({ employeeId }: { employeeId?: string }) {
  const refresh = useRefresh();
  const corrects = usePermission("CC_ATTENDANCE_MANAGE") && !!employeeId;
  const [month, setMonth] = useState(() => `${indiaToday().slice(0, 7)}-01`);
  const [correcting, setCorrecting] = useState<AttendanceDay | null>(null);
  const path = `${HR}/attendance?month=${month}${employeeId ? `&employeeId=${employeeId}` : ""}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<AttendanceDay[]>(path) });
  const title = new Date(`${month}T00:00:00`).toLocaleDateString("en-IN", { month: "long", year: "numeric" });
  return (
    <Section
      title={title}
      action={
        <div className="flex gap-2">
          <Button size="sm" variant="outline" onClick={() => setMonth(shiftMonth(month, -1))}>Previous month</Button>
          <Button size="sm" variant="outline" onClick={() => setMonth(shiftMonth(month, 1))}>Next month</Button>
        </div>
      }
    >
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">You cannot see this person&apos;s attendance.</p>
      ) : (
        <div className="overflow-x-auto">
          <Table aria-label="Attendance">
            <TableHeader>
              <TableRow>
                <TableHead>Day</TableHead>
                <TableHead>Status</TableHead>
                <TableHead>In</TableHead>
                <TableHead>Out</TableHead>
                <TableHead>Worked</TableHead>
                <TableHead />
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((day) => (
                <TableRow key={day.day}>
                  <TableCell>{new Date(`${day.day}T00:00:00`).toLocaleDateString("en-IN", { weekday: "short", day: "numeric" })}</TableCell>
                  <TableCell>
                    {ATTENDANCE_LABEL[day.kind] && (
                      <span className={`rounded-full px-2 py-0.5 text-xs ${ATTENDANCE_TONE[day.kind]}`}>{ATTENDANCE_LABEL[day.kind]}</span>
                    )}
                    {day.holiday && <span className="ml-2 text-xs text-muted-foreground">{day.holiday}</span>}
                    {day.leaveNumber && day.kind === "LEAVE" && <span className="ml-2 text-xs text-muted-foreground">{day.leaveNumber}</span>}
                    {day.corrected && <span className="ml-2 text-xs text-muted-foreground" title={day.correctedReason ?? ""}>corrected by HR</span>}
                  </TableCell>
                  <TableCell>{clock(day.checkedInAt)}</TableCell>
                  <TableCell>{clock(day.checkedOutAt)}</TableCell>
                  <TableCell>{worked(day.workedMinutes)}</TableCell>
                  <TableCell className="text-right">
                    {corrects && !["FUTURE", "BEFORE_JOINING"].includes(day.kind) && (
                      <Button size="sm" variant="ghost" onClick={() => setCorrecting(day)}>Correct</Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {correcting && employeeId && (
        <RecordDialog
          title={`Correct ${correcting.day}`}
          fields={[
            { name: "in", label: "In (India time)", type: "time", required: true },
            { name: "out", label: "Out (India time)", type: "time" },
            REASON_FIELD,
          ]}
          record={{ in: clock(correcting.checkedInAt) || "09:30", out: clock(correcting.checkedOutAt) }}
          onClose={() => setCorrecting(null)}
          onSubmit={async (values) => {
            const at = (time: unknown) => (time ? new Date(`${correcting.day}T${time}:00+05:30`).toISOString() : null);
            await api.put(`${HR}/attendance/${employeeId}/${correcting.day}`, {
              checkedInAt: at(values.in),
              checkedOutAt: at(values.out),
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

// Records --------------------------------------------------------------------------------------------------------------

const RECORD_FIELDS: FieldDef[] = [
  { name: "dateOfBirth", label: "Date of birth", type: "date" },
  { name: "personalEmail", label: "Personal email", type: "email" },
  { name: "personalPhone", label: "Personal phone" },
  { name: "address", label: "Address", type: "textarea" },
  { name: "emergencyContactName", label: "Emergency contact" },
  { name: "emergencyContactPhone", label: "Emergency contact's phone" },
  REASON_FIELD,
];

/** The personal file: nothing at all for whoever may not read it. */
export function PersonalFile({ employeeId }: { employeeId: string }) {
  const refresh = useRefresh();
  const [dialog, setDialog] = useState<"record" | "pay" | null>(null);
  const path = `${HR}/records/${employeeId}`;
  const { data: record } = useQuery({ queryKey: [path], queryFn: () => api.get<HrRecord>(path), retry: false });
  if (!record) return null;
  const rupees = (value: number | null) =>
    value === null ? "Not recorded" : new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 0 }).format(value);
  return (
    <>
      <Section
        title="Personal file"
        action={record.editable ? <Button size="sm" variant="outline" onClick={() => setDialog("record")}>Change personal details</Button> : undefined}
      >
        <p className="mb-3 text-xs text-muted-foreground">Seen only by HR and by the person it is about.</p>
        <Details
          items={[
            ["Date of birth", record.dateOfBirth ?? "Not recorded"],
            ["Personal email", record.personalEmail ?? "Not recorded"],
            ["Personal phone", record.personalPhone ?? "Not recorded"],
            ["Address", record.address ?? "Not recorded"],
            ["Emergency contact", [record.emergencyContactName, record.emergencyContactPhone].filter(Boolean).join(", ") || "Not recorded"],
          ]}
        />
      </Section>
      {record.payVisible && (
        <Section title="Pay" action={record.payEditable ? <Button size="sm" variant="outline" onClick={() => setDialog("pay")}>Change pay</Button> : undefined}>
          <Details items={[["Pay grade", record.payGrade ?? "Not recorded"], ["Annual CTC", rupees(record.annualCtc)]]} />
        </Section>
      )}
      <Documents employeeId={employeeId} manage={record.editable} />
      {dialog === "record" && (
        <RecordDialog
          title={`Change ${record.fullName}'s personal details`}
          fields={RECORD_FIELDS}
          record={record}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(path, { ...nullable(values), version: record.version });
            await refresh();
          }}
        />
      )}
      {dialog === "pay" && (
        <RecordDialog
          title={`Change ${record.fullName}'s pay`}
          fields={[{ name: "payGrade", label: "Pay grade" }, { name: "annualCtc", label: "Annual CTC (₹)", type: "decimal" }, REASON_FIELD]}
          record={{ payGrade: record.payGrade, annualCtc: record.annualCtc === null ? "" : String(record.annualCtc) }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/pay`, { ...nullable(values), version: record.payVersion ?? 0 });
            await refresh();
          }}
        />
      )}
    </>
  );
}

function Documents({ employeeId, manage }: { employeeId: string; manage: boolean }) {
  const refresh = useRefresh();
  const { failure, attempt } = useFailure();
  const [kind, setKind] = useState("OFFER_LETTER");
  const [removing, setRemoving] = useState<HrDocument | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const path = `${HR}/records/${employeeId}/documents`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<HrDocument[]>(path) });
  return (
    <Section title="Documents">
      {failure && <p role="alert" className="mb-2 text-sm text-destructive">{failure}</p>}
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul className="divide-y text-sm">
          {data.length === 0 && <li className="py-2 text-muted-foreground">No documents.</li>}
          {data.map((document) => (
            <li key={document.id} className="flex flex-wrap items-center gap-3 py-2">
              <a className="font-medium text-primary hover:underline" href={`/api/v1${HR}/documents/${document.id}`}>
                {document.fileName}
              </a>
              <span className="text-muted-foreground">
                {DOCUMENT_KIND_LABEL[document.kind]}, {document.uploadedBy}, {formatDateTime(document.uploadedAt)}
              </span>
              {manage && (
                <Button variant="ghost" size="sm" className="ml-auto" onClick={() => setRemoving(document)}>
                  Remove {document.fileName}
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      {manage && (
        <div className="mt-3 flex flex-wrap items-end gap-3">
          <div className="space-y-1.5">
            <Label htmlFor="document-kind">Kind</Label>
            <select id="document-kind" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={kind} onChange={(event) => setKind(event.target.value)}>
              {DOCUMENT_KIND_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
            </select>
          </div>
          <Input
            ref={input}
            className="max-w-xs"
            type="file"
            aria-label="Add a document"
            onChange={(event) => {
              const file = event.target.files?.[0];
              if (!file) return;
              const form = new FormData();
              form.set("file", file);
              attempt(async () => {
                try {
                  await api.upload(`${path}?kind=${kind}`, form);
                  await refresh();
                } finally {
                  if (input.current) input.current.value = "";
                }
              });
            }}
          />
        </div>
      )}
      {removing && (
        <RecordDialog
          title={`Remove ${removing.fileName}`}
          fields={[REASON_FIELD]}
          onClose={() => setRemoving(null)}
          onSubmit={async (values) => {
            await api.delete(`${HR}/documents/${removing.id}?reason=${encodeURIComponent(String(values.reason))}`);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

/** The HR roles HR gives, for the HR Manager. */
export function HrRoles({ employeeId }: { employeeId: string }) {
  const refresh = useRefresh();
  const assigns = usePermission("CC_HR_ROLE_ASSIGN");
  const [changing, setChanging] = useState<HrRole | null>(null);
  const path = `${HR}/roles/${employeeId}`;
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<HrRole[]>(path), enabled: assigns });
  if (!assigns || !data) return null;
  return (
    <Section title="HR roles">
      <ul className="divide-y text-sm">
        {data.map((role) => (
          <li key={role.code} className="flex items-center gap-3 py-2">
            <span className="flex-1">{role.name}</span>
            <span className="text-muted-foreground">{role.held ? "Holds it" : "Does not hold it"}</span>
            {role.changeable && (
              <Button size="sm" variant="outline" onClick={() => setChanging(role)}>
                {role.held ? `Take ${role.name} away` : `Give ${role.name}`}
              </Button>
            )}
          </li>
        ))}
      </ul>
      {changing && (
        <RecordDialog
          title={changing.held ? `Take ${changing.name} away` : `Give ${changing.name}`}
          fields={[REASON_FIELD]}
          onClose={() => setChanging(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/${changing.code}`, { hold: !changing.held, reason: values.reason });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

/** Links from an employee's page to their leave and attendance, for their manager and HR. */
export function WorkLinks({ employeeId }: { employeeId: string }) {
  return (
    <p className="flex gap-4 text-sm">
      <RecordLink href={`/platform/leave?employeeId=${employeeId}`}>Their leave</RecordLink>
      <RecordLink href={`/platform/attendance?employeeId=${employeeId}`}>Their attendance</RecordLink>
    </p>
  );
}
