"use client";

import { useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { SegmentBuilder } from "@/components/platform/segment-builder";
import { PageHeader, QueryState } from "@/components/records/parts";
import { api } from "@/lib/api";
import { ANALYTICS } from "@/lib/datasets";
import type { Dataset } from "@/lib/types";

export default function NewSegmentPage() {
  const router = useRouter();
  const { data, error } = useQuery({
    queryKey: [`${ANALYTICS}/datasets`],
    queryFn: () => api.get<Dataset[]>(`${ANALYTICS}/datasets`),
  });
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader title="New segment" subtitle="Choose a dataset open to you and the conditions that put an organisation in it." />
      {!data ? (
        <QueryState error={error} />
      ) : (
        <SegmentBuilder
          datasets={data.filter(({ readable }) => readable)}
          onSaved={(segment) => router.push(`/platform/segments/${segment.id}`)}
        />
      )}
    </div>
  );
}
