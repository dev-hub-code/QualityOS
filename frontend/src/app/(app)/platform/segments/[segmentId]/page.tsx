"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { MonthRange } from "@/components/platform/report-result";
import { useFailure } from "@/components/platform/sales-parts";
import { SegmentBuilder, SegmentResultView } from "@/components/platform/segment-builder";
import { PageHeader, QueryState, Section, useRefresh } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { api } from "@/lib/api";
import { ANALYTICS, formatCell, lastTwelveMonths, monthStart, OP_LABEL } from "@/lib/datasets";
import type { Dataset, Segment, SegmentResult } from "@/lib/types";

export default function SegmentPage() {
  const { segmentId } = useParams<{ segmentId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const confirm = useConfirm();
  const [editing, setEditing] = useState(false);
  const [range, setRange] = useState(lastTwelveMonths);
  const [month, setMonth] = useState<string | null>(null);
  const { failure, attempt } = useFailure();
  const path = `${ANALYTICS}/segments/${segmentId}`;
  const { data: segment, error } = useQuery({ queryKey: [path], queryFn: () => api.get<Segment>(path) });
  const { data: datasets = [] } = useQuery({
    queryKey: [`${ANALYTICS}/datasets`],
    queryFn: () => api.get<Dataset[]>(`${ANALYTICS}/datasets`),
  });
  const query = `from=${monthStart(range.from)}&to=${monthStart(range.to)}${month ? `&month=${monthStart(month)}` : ""}`;
  const { data: result, error: resultError } = useQuery({
    queryKey: [path, "result", query],
    queryFn: () => api.get<SegmentResult>(`${path}/result?${query}`),
    enabled: Boolean(segment?.readable) && !editing,
    placeholderData: keepPreviousData,
  });
  if (!segment) return <QueryState error={error} />;
  const columns = datasets.find(({ code }) => code === segment.datasetCode)?.columns ?? [];
  const column = (name: string) => columns.find((candidate) => candidate.name === name);

  if (editing) {
    return (
      <div className="max-w-5xl space-y-6">
        <PageHeader title={`Change ${segment.name}`}>
          <Button variant="outline" onClick={() => setEditing(false)}>
            Back
          </Button>
        </PageHeader>
        {datasets.length > 0 && (
          <SegmentBuilder
            datasets={datasets.filter(({ readable }) => readable)}
            segment={segment}
            onSaved={async () => {
              await refresh();
              setEditing(false);
            }}
          />
        )}
      </div>
    );
  }

  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader
        title={segment.name}
        subtitle={`${segment.number} · ${segment.datasetName} · ${segment.mine ? "Yours" : `By ${segment.owner}`}${segment.shared ? " · Shared" : ""}${
          segment.description ? ` · ${segment.description}` : ""
        }`}
      >
        {segment.mine && segment.readable && (
          <Button variant="outline" onClick={() => setEditing(true)}>
            Change
          </Button>
        )}
        {segment.mine && (
          <Button
            variant="ghost"
            onClick={async () => {
              const sure = await confirm({
                title: `Delete ${segment.name}?`,
                description: "Reports that use it stop running until it is taken out of them.",
                confirmLabel: "Delete segment",
                danger: true,
              });
              if (!sure) return;
              await attempt(async () => {
                await api.delete(`${path}?version=${segment.version}`);
                router.push("/platform/segments");
              });
            }}
          >
            Delete
          </Button>
        )}
      </PageHeader>
      {failure && (
        <p className="text-sm text-destructive" role="alert">
          {failure}
        </p>
      )}
      <Section title="Conditions">
        <p className="mb-2 text-sm text-muted-foreground">
          An organisation is in it in a month when at least one of its rows that month meets every condition:
        </p>
        <ul className="list-disc space-y-1 pl-5 text-sm">
          {segment.conditions.map((condition, index) => {
            const known = column(condition.column);
            return (
              <li key={index}>
                {known?.label ?? condition.column} {OP_LABEL[condition.op]}
                {condition.value != null && condition.value !== "" && ` ${formatCell(condition.value, known?.type ?? "TEXT")}`}
              </li>
            );
          })}
        </ul>
      </Section>
      {!segment.readable ? (
        <p className="text-sm text-muted-foreground">Its dataset is not open to any of your roles, so who is in it cannot be shown to you.</p>
      ) : (
        <Section
          title="Members"
          action={
            <MonthRange
              from={range.from}
              to={range.to}
              onChange={(next) => {
                setRange(next);
                setMonth(null);
              }}
            />
          }
        >
          {result ? <SegmentResultView result={result} onMonth={setMonth} /> : <QueryState error={resultError} />}
        </Section>
      )}
    </div>
  );
}
