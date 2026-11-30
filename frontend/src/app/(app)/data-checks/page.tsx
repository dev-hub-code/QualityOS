"use client";

import { useQuery } from "@tanstack/react-query";
import { PageHeader, QueryState, RecordLink, Section } from "@/components/records/parts";
import { api } from "@/lib/api";
import type { DataCheck } from "@/lib/types";

const PATH = "/data-checks";

/** What each check finds, and how it is put right. */
const CHECKS: Record<string, { title: string; fix: string }> = {
  BATCH_WITHOUT_EXPIRY: {
    title: "Batches with no expiry date",
    fix: "The product has a shelf life. Set the date on the batch.",
  },
  SERIALS_INCOMPLETE: {
    title: "Batches with serial numbers missing",
    fix: "Add the missing numbers on the batch. Units without one cannot be dispatched by number.",
  },
  SERIALS_LEFT_BEHIND: {
    title: "Batches with more serial numbers than goods",
    fix: "Goods left without their numbers, as older transfers did. Request a correction to remove those that left.",
  },
  SERIALS_NOT_WANTED: {
    title: "Serial numbers on products that do not have them",
    fix: "Request a correction on the batch to remove them.",
  },
  BREAKDOWN_NOT_ON_MACHINE: {
    title: "Open breakdowns the machine does not show",
    fix: "Set the machine's status, or end the breakdown.",
  },
  ORDER_OVER_PLAN_WITHOUT_REASON: {
    title: "Work orders above plan with no reason",
    fix: "Edit the draft and say why. An order already approved keeps its record, and is reviewed on the plan.",
  },
};

export default function DataChecksPage() {
  const { data, error } = useQuery({ queryKey: [PATH], queryFn: () => api.get<DataCheck[]>(PATH) });
  if (!data) return <QueryState error={error} />;
  return (
    <div className="space-y-6">
      <PageHeader
        title="Data checks"
        subtitle="Records made before a rule existed that do not meet it. Nothing is changed here: each is put right on its own page."
      />
      {data.map((check) => (
        <Section key={check.code} title={`${CHECKS[check.code]?.title ?? check.code} (${check.total})`}>
          {check.total === 0 ? (
            <p className="text-sm text-muted-foreground">None found.</p>
          ) : (
            <>
              <p className="text-sm text-muted-foreground">{CHECKS[check.code]?.fix}</p>
              <ul className="mt-2 divide-y text-sm">
                {check.records.map((record) => (
                  <li key={record.link} className="flex flex-wrap justify-between gap-x-4 py-2">
                    <RecordLink href={record.link}>{record.reference}</RecordLink>
                    <span>{record.detail}</span>
                  </li>
                ))}
              </ul>
              {check.total > check.records.length && (
                <p className="mt-2 text-sm text-muted-foreground">
                  Showing the first {check.records.length} of {check.total}.
                </p>
              )}
            </>
          )}
        </Section>
      ))}
    </div>
  );
}
