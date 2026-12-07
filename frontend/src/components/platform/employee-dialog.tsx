"use client";

import { useQuery } from "@tanstack/react-query";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { lookupAll, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { api } from "@/lib/api";
import { fromPlace, placeOptions, placeValue, STATUS_OPTIONS, today } from "@/lib/organisation";
import type { FieldDef } from "@/lib/record-form";
import type { Department, Employee, EmployeeEntry, Team } from "@/lib/types";

const EMPLOYEES = "/control-center/employees";

export function useDepartments() {
  return useQuery({
    queryKey: ["/control-center/departments"],
    queryFn: () => api.get<Department[]>("/control-center/departments"),
  });
}

export function useTeams() {
  return useQuery({ queryKey: ["/control-center/teams"], queryFn: () => api.get<Team[]>("/control-center/teams") });
}

/** Adds someone, or changes their position from a date. */
export function EmployeeDialog({ employee, onClose }: { employee?: Employee; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: departments } = useDepartments();
  const { data: teams } = useTeams();
  const { data: people } = useQuery({
    queryKey: [EMPLOYEES, "lookup"],
    queryFn: () => lookupAll<EmployeeEntry>(EMPLOYEES),
  });
  if (!departments || !teams || !people) return null;
  const held = employee ? placeValue(employee.departmentId, employee.teamId) : "";
  const managers = people
    .filter(({ id }) => id !== employee?.id)
    .map(({ id, fullName, designation }) => ({ value: id, label: designation ? `${fullName}, ${designation}` : fullName }));
  // Whoever it is now may be outside what the reader can see, and must not be lost by saving.
  if (employee?.managerId && !managers.some(({ value }) => value === employee.managerId)) {
    managers.push({ value: employee.managerId, label: employee.managerName ?? "Current manager" });
  }
  const fields: FieldDef[] = [
    { name: "fullName", label: "Name", required: true },
    ...(employee?.linked ? [] : [{ name: "email", label: "Work email", type: "email" as const, required: true }]),
    { name: "designation", label: "Designation" },
    { name: "place", label: "Department and team", type: "select", options: placeOptions(departments, teams, held) },
    { name: "managerId", label: "Reports to", type: "select", options: managers },
    {
      name: "status",
      label: "Status",
      type: "select",
      required: true,
      options: employee ? STATUS_OPTIONS : STATUS_OPTIONS.filter(({ value }) => value === "ACTIVE" || value === "PROBATION"),
    },
    employee
      ? { name: "effectiveOn", label: "Effective on", type: "date", required: true }
      : { name: "joinedOn", label: "Joined on", type: "date", required: true },
    REASON_FIELD,
  ];
  return (
    <RecordDialog
      title={employee ? `Change ${employee.fullName}` : "Add employee"}
      fields={fields}
      record={
        employee
          ? { ...employee, place: held, effectiveOn: today() }
          : { status: "ACTIVE", joinedOn: today() }
      }
      onClose={onClose}
      onSubmit={async ({ place, ...values }) => {
        const request = { ...(employee ? { email: employee.email } : {}), ...values, ...fromPlace(place) };
        if (employee) await api.put(`${EMPLOYEES}/${employee.id}`, { ...request, version: employee.version });
        else await api.post(EMPLOYEES, request);
        await refresh();
      }}
    />
  );
}
