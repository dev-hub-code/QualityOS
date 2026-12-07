"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { salesTime } from "@/components/platform/sales-parts";
import { QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { budget, OPENING_STATUS_LABEL, STAGE_LABEL } from "@/lib/recruitment";
import type { Candidate, MyInterview, Opening, RecruitmentPerson } from "@/lib/types";

export const RECRUITMENT = "/control-center/recruitment";

export const useRecruitmentPeople = (enabled: boolean) =>
  useQuery({
    queryKey: [`${RECRUITMENT}/people`],
    queryFn: () => api.get<RecruitmentPerson[]>(`${RECRUITMENT}/people`),
    enabled,
  });

export function OpeningsTable({ openings }: { openings: Opening[] }) {
  if (openings.length === 0) return <p className="text-sm text-muted-foreground">No openings.</p>;
  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Opening</TableHead>
            <TableHead>Department</TableHead>
            <TableHead>Hired</TableHead>
            <TableHead>In progress</TableHead>
            <TableHead>Budget a year</TableHead>
            <TableHead>Status</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {openings.map((opening) => (
            <TableRow key={opening.id}>
              <TableCell className="max-w-72 font-medium">
                <Link href={`/platform/recruitment/${opening.id}`} className="hover:underline">
                  <span className="mr-2 text-muted-foreground">{opening.number}</span>
                  {opening.title}
                </Link>
              </TableCell>
              <TableCell>{opening.department}</TableCell>
              <TableCell>{opening.hired} of {opening.headcount}</TableCell>
              <TableCell>{opening.activeCandidates}</TableCell>
              <TableCell>{budget(opening.budgetMin, opening.budgetMax)}</TableCell>
              <TableCell><StatusBadge status={opening.status} label={OPENING_STATUS_LABEL[opening.status]} /></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

export function CandidatesTable({ candidates, showOpening }: { candidates: Candidate[]; showOpening?: boolean }) {
  if (candidates.length === 0) return <p className="text-sm text-muted-foreground">No candidates.</p>;
  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Candidate</TableHead>
            {showOpening && <TableHead>Opening</TableHead>}
            <TableHead>Stage</TableHead>
            <TableHead>Since</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {candidates.map((candidate) => (
            <TableRow key={candidate.id}>
              <TableCell className="font-medium">
                <Link href={`/platform/recruitment/candidates/${candidate.id}`} className="hover:underline">
                  <span className="mr-2 text-muted-foreground">{candidate.number}</span>
                  {candidate.fullName ?? "Erased"}
                </Link>
              </TableCell>
              {showOpening && <TableCell>{candidate.openingTitle}</TableCell>}
              <TableCell><StatusBadge status={candidate.stage} label={STAGE_LABEL[candidate.stage]} /></TableCell>
              <TableCell>{salesTime(candidate.stageChangedAt)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

/** How long candidates not hired are kept before they are erased. */
export function Retention() {
  const refresh = useRefresh();
  const sets = usePermission("CC_RECRUIT_SETTINGS");
  const [editing, setEditing] = useState(false);
  const path = `${RECRUITMENT}/settings`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<{ retentionMonths: number; version: number }>(path) });
  return (
    <Section title="Keeping candidates" action={sets && data ? <Button size="sm" variant="outline" onClick={() => setEditing(true)}>Change</Button> : undefined}>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <p className="text-sm">
          Candidates turned down, or who withdrew, are erased {data.retentionMonths} months later: their name, contact details,
          resume, notes and history. Only their stage and dates are kept.
        </p>
      )}
      {editing && data && (
        <RecordDialog
          title="Keeping candidates"
          fields={[{ name: "retentionMonths", label: "Months to keep", type: "decimal", whole: true, required: true }, REASON_FIELD]}
          record={{ retentionMonths: String(data.retentionMonths) }}
          onClose={() => setEditing(false)}
          onSubmit={async (values) => {
            await api.put(path, { retentionMonths: Number(values.retentionMonths), reason: values.reason, version: data.version });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

/** Interviews the reader is on, and the openings they hire for. Everyone may be asked to interview. */
export function MyInterviews() {
  const [upcoming, setUpcoming] = useState(true);
  const path = `${RECRUITMENT}/interviews/mine?upcoming=${upcoming}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<MyInterview[]>(path) });
  return (
    <Section
      title={upcoming ? "Waiting for me" : "All my interviews"}
      action={<Button size="sm" variant="outline" onClick={() => setUpcoming(!upcoming)}>{upcoming ? "Show all" : "Show waiting"}</Button>}
    >
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">No interviews.</p>
      ) : (
        <ul aria-label="My interviews" className="divide-y text-sm">
          {data.map((interview) => (
            <li key={interview.id} className="flex flex-wrap items-center gap-3 py-2">
              <Link href={`/platform/recruitment/candidates/${interview.candidateId}`} className="font-medium hover:underline">
                {interview.round}: {interview.candidateName ?? interview.candidateNumber}
              </Link>
              <span className="text-muted-foreground">{interview.openingTitle}</span>
              <span className="ml-auto">{salesTime(interview.scheduledAt)}</span>
              <StatusBadge
                status={interview.status === "CANCELLED" ? "CANCELLED" : interview.submitted ? "COMPLETED" : "PENDING"}
                label={interview.status === "CANCELLED" ? "Cancelled" : interview.submitted ? "Scorecard given" : "Scorecard due"}
              />
            </li>
          ))}
        </ul>
      )}
    </Section>
  );
}

export function OpeningsIHireFor() {
  const path = `${RECRUITMENT}/openings?view=ACTIVE&size=50`;
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<Opening>>(path) });
  if (!data || data.items.length === 0) return null;
  return (
    <Section title="Openings">
      <OpeningsTable openings={data.items} />
    </Section>
  );
}

export const joinsLabel = (day: string) => `joining ${formatCalendarDay(day)}`;
