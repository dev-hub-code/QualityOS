"use client";

import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { Suspense } from "react";
import { AttendanceMonth } from "@/components/platform/hr-parts";
import { useFailure } from "@/components/platform/sales-parts";
import { PageHeader, Section, useRefresh } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import { indiaToday } from "@/lib/hr";
import type { AttendanceDay, Employee } from "@/lib/types";

const clock = (value: string) =>
  new Date(value).toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Kolkata" });

function Today() {
  const refresh = useRefresh();
  const { failure, attempt } = useFailure();
  const today = indiaToday();
  const path = `/control-center/hr/attendance?month=${today.slice(0, 7)}-01`;
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<AttendanceDay[]>(path) });
  const day = data?.find((entry) => entry.day === today);
  const act = (action: "check-in" | "check-out") =>
    attempt(async () => {
      await api.post(`/control-center/hr/attendance/${action}`, {});
      await refresh();
    });
  return (
    <Section title="Today">
      <div className="flex flex-wrap items-center gap-3 text-sm">
        {!day?.checkedInAt && <Button onClick={() => act("check-in")}>Check in</Button>}
        {day?.checkedInAt && <span>Checked in at {clock(day.checkedInAt)}</span>}
        {day?.checkedInAt && !day.checkedOutAt && <Button variant="outline" onClick={() => act("check-out")}>Check out</Button>}
        {day?.checkedOutAt && <span>Checked out at {clock(day.checkedOutAt)}</span>}
      </div>
      <p className="mt-2 text-xs text-muted-foreground">India time. Leave and holidays fill themselves in. HR corrects a day you missed.</p>
      {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
    </Section>
  );
}

function AttendancePage() {
  const employeeId = useSearchParams().get("employeeId") ?? undefined;
  const path = `/control-center/employees/${employeeId}`;
  const { data: employee } = useQuery({ queryKey: [path], queryFn: () => api.get<Employee>(path), enabled: !!employeeId, retry: false });
  return (
    <div className="space-y-6">
      <PageHeader
        title={employeeId ? `${employee?.fullName ?? "Their"} attendance` : "Attendance"}
        subtitle={employeeId ? "What their manager and HR see." : "Check in when you start, and out when you finish."}
      />
      {!employeeId && <Today />}
      <AttendanceMonth employeeId={employeeId} />
    </div>
  );
}

export default function Page() {
  return (
    <Suspense>
      <AttendancePage />
    </Suspense>
  );
}
