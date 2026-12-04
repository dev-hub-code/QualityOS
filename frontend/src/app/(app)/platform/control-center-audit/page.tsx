"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Suspense, useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useDepartments } from "@/components/platform/employee-dialog";
import {
  PageHeader,
  QueryState,
  Section,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { api, type PageResponse } from "@/lib/api";
import {
  auditQuery,
  describeFilters,
  NO_FILTERS,
  setFilters,
  type AuditFilters,
} from "@/lib/control-center-audit";
import { formatDateTime } from "@/lib/dates";
import type { AuditExport, ControlCenterAuditEntry } from "@/lib/types";

const PATH = "/control-center/audit-logs";
const PAGE_SIZE = 25;
const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

function Entry({
  entry,
  onClose,
}: {
  entry: ControlCenterAuditEntry;
  onClose: () => void;
}) {
  const rows: [string, string | null][] = [
    ["Time", formatDateTime(entry.occurredAt)],
    ["Who", entry.actor],
    ["Action", entry.action],
    ["Record", `${entry.entityType} ${entry.entityId}`],
    ["Department", entry.department],
    ["Reason", entry.reason],
    ["Correlation ID", entry.correlationId],
    ["IP address", entry.ipAddress],
  ];
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Audit entry</DialogTitle>
        </DialogHeader>
        <dl className="grid grid-cols-[9rem_1fr] gap-x-3 gap-y-1 text-sm">
          {rows.map(([label, value]) => (
            <div key={label} className="contents">
              <dt className="text-muted-foreground">{label}</dt>
              <dd className="break-all">{value || "None"}</dd>
            </div>
          ))}
        </dl>
        {(["before", "after"] as const).map(
          (side) =>
            entry[side] && (
              <div key={side}>
                <p className="text-sm font-medium">
                  {side === "before" ? "Before" : "After"}
                </p>
                <pre className="max-h-48 overflow-auto rounded-md bg-muted p-2 text-xs">
                  {JSON.stringify(entry[side], null, 2)}
                </pre>
              </div>
            ),
        )}
      </DialogContent>
    </Dialog>
  );
}

function Exports({
  departmentName,
}: {
  departmentName: (id: string) => string;
}) {
  const { data } = useQuery({
    queryKey: [`${PATH}/exports`],
    queryFn: () => api.get<AuditExport[]>(`${PATH}/exports`),
  });
  if (!data || data.length === 0) return null;
  return (
    <Section title="Exports">
      <p className="mb-3 text-sm text-muted-foreground">
        Each file is kept for seven days, for whoever exported it. The record of
        the export stays.
      </p>
      <Table aria-label="Exports">
        <TableHeader>
          <TableRow>
            <TableHead>When</TableHead>
            <TableHead>By</TableHead>
            <TableHead>Of</TableHead>
            <TableHead>Reason</TableHead>
            <TableHead className="text-right">File</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.map((item) => (
            <TableRow key={item.id}>
              <TableCell className="whitespace-nowrap">
                {formatDateTime(item.createdAt)}
              </TableCell>
              <TableCell>{item.exportedBy}</TableCell>
              <TableCell>
                {describeFilters(item.filters, departmentName)}, {item.rowCount}{" "}
                {item.rowCount === 1 ? "entry" : "entries"}
              </TableCell>
              <TableCell className="max-w-48 truncate">{item.reason}</TableCell>
              <TableCell className="text-right">
                {item.mine && item.available ? (
                  <a
                    className="underline underline-offset-4"
                    href={`/api/v1${PATH}/exports/${item.id}/file`}
                  >
                    Download {item.fileName}
                  </a>
                ) : (
                  <span className="text-muted-foreground">
                    {item.available ? "Not yours" : "Erased"}
                  </span>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Section>
  );
}

function AuditLog() {
  const refresh = useRefresh();
  const [filters, setAll] = useState<AuditFilters>(NO_FILTERS);
  const [page, setPage] = useState(0);
  const [viewing, setViewing] = useState<ControlCenterAuditEntry | null>(null);
  const [exporting, setExporting] = useState(false);
  const { data: departments = [] } = useDepartments();
  const path = `${PATH}?${auditQuery(filters, page, PAGE_SIZE)}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<ControlCenterAuditEntry>>(path),
    placeholderData: keepPreviousData,
  });
  const set = (name: keyof AuditFilters, value: string) => {
    setAll({ ...filters, [name]: value });
    setPage(0);
  };
  const departmentName = (id: string) =>
    departments.find((department) => department.id === id)?.name ?? id;
  const text = (
    name: keyof AuditFilters,
    label: string,
    placeholder: string,
    upper = false,
  ) => (
    <div className="space-y-1.5">
      <Label htmlFor={`cc-audit-${name}`}>{label}</Label>
      <Input
        id={`cc-audit-${name}`}
        placeholder={placeholder}
        value={filters[name]}
        onChange={(event) =>
          set(
            name,
            upper ? event.target.value.toUpperCase() : event.target.value,
          )
        }
      />
    </div>
  );
  return (
    <div className="space-y-6">
      <PageHeader
        title="Control Center audit"
        subtitle="What was done inside the Control Center: roles, people, approvals, handovers and settings. Entries cannot be edited or deleted."
      >
        <Button
          variant="outline"
          onClick={() => setExporting(true)}
          disabled={!data || data.totalItems === 0}
        >
          Export CSV
        </Button>
      </PageHeader>
      <div className="flex flex-wrap items-end gap-3">
        {text("actor", "Who", "Email, name or system")}
        {text("action", "Action", "PRIVILEGED_ROLE", true)}
        {text("entityType", "Record type", "EMPLOYEE")}
        {text("entityId", "Record", "Its ID")}
        <div className="space-y-1.5">
          <Label htmlFor="cc-audit-department">Department</Label>
          <select
            id="cc-audit-department"
            className={SELECT_CLASS}
            value={filters.departmentId}
            onChange={(event) => set("departmentId", event.target.value)}
          >
            <option value="">Any</option>
            {departments.map((department) => (
              <option key={department.id} value={department.id}>
                {department.name}
              </option>
            ))}
          </select>
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="cc-audit-from">From</Label>
          <Input
            id="cc-audit-from"
            type="date"
            value={filters.from}
            onChange={(event) => set("from", event.target.value)}
          />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="cc-audit-to">To</Label>
          <Input
            id="cc-audit-to"
            type="date"
            value={filters.to}
            onChange={(event) => set("to", event.target.value)}
          />
        </div>
        {Object.keys(setFilters(filters)).length > 0 && (
          <Button
            variant="ghost"
            onClick={() => (setAll(NO_FILTERS), setPage(0))}
          >
            Clear
          </Button>
        )}
      </div>
      {!data ? (
        <QueryState error={error} />
      ) : data.items.length === 0 ? (
        <p className="text-sm text-muted-foreground">No entries match.</p>
      ) : (
        <>
          <div className="overflow-x-auto">
            <Table aria-label="Audit entries">
              <TableHeader>
                <TableRow>
                  <TableHead>Time</TableHead>
                  <TableHead>Action</TableHead>
                  <TableHead>Record</TableHead>
                  <TableHead>Reason</TableHead>
                  <TableHead className="text-right">Details</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((entry) => (
                  <TableRow key={entry.id}>
                    <TableCell className="whitespace-nowrap">
                      {formatDateTime(entry.occurredAt)}
                    </TableCell>
                    <TableCell className="max-w-80 whitespace-normal break-all">
                      <div className="font-medium">{entry.action}</div>
                      <div className="text-sm text-muted-foreground">
                        {entry.actor ?? "Not known"}
                      </div>
                    </TableCell>
                    <TableCell className="max-w-56 whitespace-normal break-all">
                      {entry.entityType}
                      {entry.department && (
                        <div className="text-xs text-muted-foreground">
                          {entry.department}
                        </div>
                      )}
                    </TableCell>
                    <TableCell className="max-w-48 truncate">
                      {entry.reason}
                    </TableCell>
                    <TableCell className="text-right">
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setViewing(entry)}
                      >
                        View
                      </Button>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          <div className="flex items-center justify-between text-sm">
            <span>{data.totalItems} entries</span>
            <span className="space-x-2">
              <Button
                size="sm"
                variant="outline"
                disabled={page === 0}
                onClick={() => setPage(page - 1)}
              >
                Previous
              </Button>
              <Button
                size="sm"
                variant="outline"
                disabled={(page + 1) * PAGE_SIZE >= data.totalItems}
                onClick={() => setPage(page + 1)}
              >
                Next
              </Button>
            </span>
          </div>
        </>
      )}
      <Exports departmentName={departmentName} />
      {viewing && <Entry entry={viewing} onClose={() => setViewing(null)} />}
      {exporting && (
        <RecordDialog
          title={`Export ${describeFilters(setFilters(filters), departmentName)}`}
          fields={[REASON_FIELD]}
          onClose={() => setExporting(false)}
          onSubmit={async (values) => {
            await api.post(`${PATH}/exports`, {
              ...setFilters(filters),
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}

export default function ControlCenterAuditPage() {
  return (
    <Suspense>
      <AuditLog />
    </Suspense>
  );
}
