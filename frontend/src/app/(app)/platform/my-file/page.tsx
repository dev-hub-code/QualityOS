"use client";

import { useQuery } from "@tanstack/react-query";
import { PersonalFile } from "@/components/platform/hr-parts";
import { PageHeader, QueryState } from "@/components/records/parts";
import { api } from "@/lib/api";
import type { HrRecord } from "@/lib/types";

/** One's own personal file: what HR keeps about you. */
export default function MyFilePage() {
  const { data: me, error } = useQuery({
    queryKey: ["/control-center/hr/me"],
    queryFn: () => api.get<HrRecord>("/control-center/hr/me"),
  });
  if (!me) return <QueryState error={error} />;
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title="My personal file" subtitle="What HR keeps about you. Ask HR to correct anything here." />
      <PersonalFile employeeId={me.employeeId} />
    </div>
  );
}
