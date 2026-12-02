"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useSearchParams } from "next/navigation";
import { Suspense, useState } from "react";
import { EmployeeDialog, useDepartments, useTeams } from "@/components/platform/employee-dialog";
import { DataTable } from "@/components/records/data-table";
import { PageHeader, RecordLink, StatusBadge } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { placeOptions, fromPlace, STATUS_LABEL, STATUS_OPTIONS } from "@/lib/organisation";
import type { EmployeeEntry } from "@/lib/types";

const SELECT_CLASS = "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

const COLUMNS: ColumnDef<EmployeeEntry>[] = [
  { header: "Number", accessorKey: "employeeNumber" },
  {
    header: "Name",
    cell: ({ row: { original } }) => (
      <>
        <RecordLink href={`/platform/employees/${original.id}`}>{original.fullName}</RecordLink>
        <div className="text-sm [overflow-wrap:anywhere] text-muted-foreground">{original.email}</div>
      </>
    ),
  },
  { header: "Designation", accessorFn: ({ designation }) => designation ?? "—" },
  { header: "Department", accessorFn: ({ departmentName }) => departmentName ?? "—" },
  { header: "Team", accessorFn: ({ teamName }) => teamName ?? "—" },
  { header: "Reports to", accessorFn: ({ managerName }) => managerName ?? "—" },
  {
    header: "Status",
    cell: ({ row: { original } }) => <StatusBadge status={original.status} label={STATUS_LABEL[original.status]} />,
  },
  { header: "Access", accessorFn: ({ hasAccess }) => (hasAccess ? "Yes" : "No") },
];

function Employees() {
  const params = useSearchParams();
  const manage = usePermission("CC_EMPLOYEE_MANAGE");
  const { data: departments = [] } = useDepartments();
  const { data: teams = [] } = useTeams();
  const [place, setPlace] = useState(params.get("teamId") ? `|${params.get("teamId")}` : params.get("departmentId") ? `${params.get("departmentId")}|` : "");
  const [status, setStatus] = useState("");
  const [adding, setAdding] = useState(false);
  const { departmentId, teamId } = fromPlace(place);
  const filter = new URLSearchParams(
    Object.entries({ departmentId: departmentId ?? "", teamId: teamId ?? "", status }).filter(([, value]) => value),
  ).toString();
  const options = placeOptions(departments, teams);
  // A link from a team names the team alone.
  const chosen = options.find(({ value }) => value === place) ?? options.find(({ value }) => teamId && value.endsWith(`|${teamId}`));
  return (
    <div className="space-y-6">
      <PageHeader title="Employees" subtitle="ProductionOS's own people, as far as your roles reach.">
        {manage && <Button onClick={() => setAdding(true)}>Add employee</Button>}
      </PageHeader>
      <div className="flex flex-wrap gap-4">
        <div className="space-y-1.5">
          <Label htmlFor="employee-place">Department or team</Label>
          <select id="employee-place" className={SELECT_CLASS} value={chosen?.value ?? ""} onChange={(event) => setPlace(event.target.value)}>
            <option value="">All</option>
            {options.map(({ value, label }) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="employee-status">Status</Label>
          <select id="employee-status" className={SELECT_CLASS} value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">Everyone here now</option>
            {STATUS_OPTIONS.map(({ value, label }) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
            <option value="ANY">Everyone, including those who left</option>
          </select>
        </div>
      </div>
      <DataTable<EmployeeEntry>
        key={filter}
        path="/control-center/employees"
        columns={COLUMNS}
        filter={filter}
        searchLabel="Search employees"
        emptyMessage="No employees match."
      />
      {adding && <EmployeeDialog onClose={() => setAdding(false)} />}
    </div>
  );
}

export default function EmployeesPage() {
  return (
    <Suspense>
      <Employees />
    </Suspense>
  );
}
