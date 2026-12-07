"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { EmployeeDialog } from "@/components/platform/employee-dialog";
import { HrRoles, PersonalFile, WorkLinks } from "@/components/platform/hr-parts";
import { OpenWork } from "@/components/platform/open-work";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { historyChanges, kindLabel, SCOPE_OPTIONS, STATUS_LABEL } from "@/lib/organisation";
import type { ControlCenterRole, Employee, EmployeeHistoryEntry } from "@/lib/types";

function Invite({ employee, onClose }: { employee: Employee; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: roles } = useQuery({
    queryKey: ["/control-center/roles"],
    queryFn: () => api.get<ControlCenterRole[]>("/control-center/roles"),
  });
  if (!roles) return null;
  return (
    <RecordDialog
      title={`Invite ${employee.fullName}`}
      fields={[
        {
          name: "role",
          label: "Role",
          type: "select",
          required: true,
          options: roles.filter(({ active, assignable }) => active && assignable).map(({ code, name }) => ({ value: code, label: name })),
        },
        { name: "scope", label: "Reaches", type: "select", required: true, options: SCOPE_OPTIONS },
        REASON_FIELD,
      ]}
      record={{ scope: "ORGANISATION" }}
      extra={
        <p className="text-sm text-muted-foreground">
          {employee.email} gets a link that works for seven days, and chooses their own password.
        </p>
      }
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post("/platform/invitations", { ...values, email: employee.email });
        await refresh();
      }}
    />
  );
}

export default function EmployeePage() {
  const { employeeId } = useParams<{ employeeId: string }>();
  const path = `/control-center/employees/${employeeId}`;
  const manage = usePermission("CC_EMPLOYEE_MANAGE");
  const invites = usePermission("PLATFORM_OPERATOR_MANAGE");
  const { data: employee, error } = useQuery({ queryKey: [path], queryFn: () => api.get<Employee>(path) });
  const { data: history, error: historyError } = useQuery({
    queryKey: [path, "history"],
    queryFn: () => api.get<EmployeeHistoryEntry[]>(`${path}/history`),
  });
  const [dialog, setDialog] = useState<"change" | "invite" | null>(null);
  if (!employee) return <QueryState error={error} />;
  return (
    <div className="space-y-6">
      <PageHeader
        title={employee.fullName}
        subtitle={
          <>
            {employee.employeeNumber} <StatusBadge status={employee.status} label={STATUS_LABEL[employee.status]} />
          </>
        }
      >
        {invites && !employee.linked && employee.status !== "EXITED" && (
          <Button variant="outline" onClick={() => setDialog("invite")}>
            Invite
          </Button>
        )}
        {manage && employee.editable && <Button onClick={() => setDialog("change")}>Change</Button>}
      </PageHeader>
      <Section title="Position">
        <Details
          items={[
            ["Work email", employee.email],
            ["Designation", employee.designation],
            ["Department", employee.departmentName],
            ["Team", employee.teamName],
            [
              "Reports to",
              employee.managerId && (
                <RecordLink href={`/platform/employees/${employee.managerId}`}>{employee.managerName}</RecordLink>
              ),
            ],
            ["Joined", formatDate(employee.joinedOn)],
            ...(employee.exitedOn ? [["Left", formatDate(employee.exitedOn)] as [string, string]] : []),
            ["Control Center access", employee.hasAccess ? "Yes" : "No"],
            ...(employee.roles ? [["Roles", employee.roles.join(", ") || "None"] as [string, string]] : []),
          ]}
        />
      </Section>
      {manage && employee.status !== "EXITED" && <OpenWork employeeId={employee.id} fullName={employee.fullName} />}
      <WorkLinks employeeId={employee.id} />
      <PersonalFile employeeId={employee.id} />
      <HrRoles employeeId={employee.id} />
      <Section title="History">
        {!history ? (
          <QueryState error={historyError} />
        ) : (
          <ol aria-label="History" className="space-y-4 border-l pl-4 text-sm">
            {history.map((entry, index) => (
              <li key={entry.sequence}>
                <div className="flex flex-wrap justify-between gap-x-3">
                  <span className="font-medium">
                    {kindLabel(entry.kind)} on {formatDate(entry.effectiveOn)}
                  </span>
                  <span className="text-muted-foreground">
                    Recorded {formatDateTime(entry.changedAt)}
                    {entry.changedBy && ` by ${entry.changedBy}`}
                  </span>
                </div>
                {historyChanges(entry, history[index + 1]).map((line) => (
                  <div key={line}>{line}</div>
                ))}
                <div className="text-muted-foreground">{entry.reason}</div>
              </li>
            ))}
          </ol>
        )}
      </Section>
      {dialog === "change" && <EmployeeDialog employee={employee} onClose={() => setDialog(null)} />}
      {dialog === "invite" && <Invite employee={employee} onClose={() => setDialog(null)} />}
    </div>
  );
}
