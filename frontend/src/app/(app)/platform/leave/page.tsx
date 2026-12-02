"use client";

import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { Suspense, useState } from "react";
import { AskLeaveDialog, Balances, LeaveList } from "@/components/platform/hr-parts";
import { PageHeader, RecordLink, Section } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { indiaToday } from "@/lib/hr";
import type { Employee, LeaveRequestEntry } from "@/lib/types";

function Someone({ employeeId }: { employeeId: string }) {
  const hr = usePermission("CC_LEAVE_MANAGE");
  const year = Number(indiaToday().slice(0, 4));
  const path = `/control-center/employees/${employeeId}`;
  const { data: employee } = useQuery({ queryKey: [path], queryFn: () => api.get<Employee>(path), retry: false });
  const name = employee?.fullName ?? "Their";
  return (
    <div className="space-y-6">
      <PageHeader title={employee ? `${name}'s leave` : "Leave"} subtitle="What their manager and HR see." />
      <Section title={`Balances for ${year}`}>
        <Balances employeeId={employeeId} year={year} />
      </Section>
      <Section title="Requests">
        <LeaveList view={hr ? "ALL" : "TEAM"} employeeId={employeeId} />
      </Section>
    </div>
  );
}

const VIEWS = [
  ["MINE", "Mine"],
  ["DECIDE", "To decide"],
  ["TEAM", "My team"],
  ["ALL", "Everyone"],
] as const;

function Mine() {
  const hr = usePermission("CC_LEAVE_MANAGE");
  const [view, setView] = useState<string>("MINE");
  const [year, setYear] = useState(() => Number(indiaToday().slice(0, 4)));
  const [asking, setAsking] = useState(false);
  const { data: waiting } = useQuery({
    queryKey: ["/control-center/hr/leave?view=DECIDE&size=1"],
    queryFn: () => api.get<PageResponse<LeaveRequestEntry>>("/control-center/hr/leave?view=DECIDE&size=1"),
  });
  const views = VIEWS.filter(([value]) => value !== "ALL" || hr);
  return (
    <div className="space-y-6">
      <PageHeader
        title="Leave"
        subtitle={<>Your manager decides your leave, or HR when you have none. <RecordLink href="/platform/my-file">My personal file</RecordLink></>}
      >
        <Button onClick={() => setAsking(true)}>Ask for leave</Button>
      </PageHeader>
      <Section
        title={`My balances for ${year}`}
        action={
          <div className="flex gap-2">
            <Button size="sm" variant="outline" onClick={() => setYear(year - 1)}>{year - 1}</Button>
            <Button size="sm" variant="outline" onClick={() => setYear(year + 1)}>{year + 1}</Button>
          </div>
        }
      >
        <Balances year={year} />
      </Section>
      <Section title="Requests">
        <div role="tablist" aria-label="Whose leave" className="mb-3 flex flex-wrap gap-2">
          {views.map(([value, label]) => (
            <Button key={value} role="tab" aria-selected={view === value} size="sm" variant={view === value ? "default" : "outline"} onClick={() => setView(value)}>
              {label}
              {value === "DECIDE" && waiting && waiting.totalItems > 0 && ` (${waiting.totalItems})`}
            </Button>
          ))}
        </div>
        <LeaveList key={view} view={view} />
      </Section>
      {asking && <AskLeaveDialog onClose={() => setAsking(false)} />}
    </div>
  );
}

function LeavePage() {
  const employeeId = useSearchParams().get("employeeId");
  return employeeId ? <Someone employeeId={employeeId} /> : <Mine />;
}

export default function Page() {
  return (
    <Suspense>
      <LeavePage />
    </Suspense>
  );
}
