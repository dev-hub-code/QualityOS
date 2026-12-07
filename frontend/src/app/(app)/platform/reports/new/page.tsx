"use client";

import { useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { ReportBuilder } from "@/components/platform/report-builder";
import { PageHeader, QueryState } from "@/components/records/parts";
import { api } from "@/lib/api";
import { ANALYTICS } from "@/lib/datasets";
import type { Dataset } from "@/lib/types";

export default function NewReportPage() {
  const router = useRouter();
  const { data, error } = useQuery({
    queryKey: [`${ANALYTICS}/datasets`],
    queryFn: () => api.get<Dataset[]>(`${ANALYTICS}/datasets`),
  });
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader title="New report" subtitle="Choose a dataset open to you, what to show, and preview it before saving." />
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ReportBuilder
          datasets={data.filter(({ readable }) => readable)}
          onSaved={(report) => router.push(`/platform/reports/${report.id}`)}
        />
      )}
    </div>
  );
}
