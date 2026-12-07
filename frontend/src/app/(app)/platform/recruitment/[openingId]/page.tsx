"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { blankToNull } from "@/components/platform/sales-parts";
import { PipelineBoard } from "@/components/platform/pipeline-parts";
import {
  CandidatesTable,
  RECRUITMENT,
  useRecruitmentPeople,
} from "@/components/platform/recruitment-parts";
import { CANDIDATE_STATUSES } from "@/lib/pipelines";
import {
  Details,
  PageHeader,
  QueryState,
  RecordLink,
  Section,
  StatusBadge,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import {
  budget,
  CANDIDATE_SOURCE_OPTIONS,
  OPENING_STATUS_LABEL,
  pipeline,
  STAGE_LABEL,
} from "@/lib/recruitment";
import type { Candidate, CandidateDetail, Opening } from "@/lib/types";

export default function OpeningPage() {
  const { openingId } = useParams<{ openingId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const works = usePermission("CC_RECRUIT_WORK");
  const manages = usePermission("CC_RECRUIT_MANAGE");
  const [dialog, setDialog] = useState<"add" | "cancel" | null>(null);
  const [layout, setLayout] = useState<"LIST" | "BOARD">("LIST");
  const path = `${RECRUITMENT}/openings/${openingId}`;
  const { data: opening, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<Opening>(path),
  });
  const candidatesPath = `${RECRUITMENT}/candidates?openingId=${openingId}&size=100`;
  const { data: candidates } = useQuery({
    queryKey: [candidatesPath],
    queryFn: () => api.get<PageResponse<Candidate>>(candidatesPath),
  });
  const { data: people = [] } = useRecruitmentPeople(works && dialog === "add");
  if (!opening) return <QueryState error={error} />;
  const live = ["PENDING_APPROVAL", "OPEN"].includes(opening.status);
  const inProgress = (candidates?.items ?? [])
    .filter((candidate) => !candidate.closedAt || candidate.stage === "HIRED")
    .map((candidate) => candidate.stage);
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader
        title={opening.title}
        subtitle={`${opening.number} · ${opening.department}`}
      >
        <StatusBadge
          status={opening.status}
          label={OPENING_STATUS_LABEL[opening.status]}
        />
        {works && opening.status === "OPEN" && (
          <Button onClick={() => setDialog("add")}>Add candidate</Button>
        )}
        {manages && live && (
          <Button variant="outline" onClick={() => setDialog("cancel")}>
            Cancel opening
          </Button>
        )}
      </PageHeader>
      <Section title="Opening">
        {opening.description && (
          <p className="mb-4 whitespace-pre-wrap text-sm">
            {opening.description}
          </p>
        )}
        <Details
          items={[
            ["Hiring manager", opening.hiringManager ?? "Not named"],
            ["Hired", `${opening.hired} of ${opening.headcount}`],
            [
              "Budget a year, each",
              budget(opening.budgetMin, opening.budgetMax),
            ],
            ["Raised by", opening.raisedBy],
            ...(opening.closeNote
              ? [["Closed because", opening.closeNote] as [string, string]]
              : []),
          ]}
        />
        {opening.status === "PENDING_APPROVAL" && opening.requestId && (
          <p className="mt-3 text-sm">
            Waiting for HR.{" "}
            <RecordLink href={`/platform/approvals/${opening.requestId}`}>
              Open the approval
            </RecordLink>
          </p>
        )}
      </Section>
      <Section
        title="Candidates"
        action={
          <div className="flex gap-1" role="group" aria-label="Show as">
            {(["LIST", "BOARD"] as const).map((value) => (
              <Button
                key={value}
                size="sm"
                variant={layout === value ? "default" : "outline"}
                aria-pressed={layout === value}
                onClick={() => setLayout(value)}
              >
                {value === "LIST" ? "List" : "Board"}
              </Button>
            ))}
          </div>
        }
      >
        <p
          aria-label="Pipeline"
          className="mb-3 flex flex-wrap gap-4 text-sm text-muted-foreground"
        >
          {pipeline(inProgress).map(([stage, count]) => (
            <span key={stage}>
              {STAGE_LABEL[stage]}:{" "}
              <strong className="text-foreground">{count}</strong>
            </span>
          ))}
        </p>
        {layout === "BOARD" ? (
          <PipelineBoard
            pipeline="CANDIDATE"
            statuses={CANDIDATE_STATUSES}
            query={{ openingId: opening.id }}
            works={works}
            hrefOf={(card) => `/platform/recruitment/candidates/${card.id}`}
            empty="No candidates in progress."
          />
        ) : candidates ? (
          <CandidatesTable candidates={candidates.items} />
        ) : null}
      </Section>
      {dialog === "add" && (
        <RecordDialog
          title="Add candidate"
          fields={[
            { name: "fullName", label: "Name", required: true },
            { name: "email", label: "Email", type: "email" },
            { name: "phone", label: "Phone" },
            {
              name: "source",
              label: "Came from",
              type: "select",
              required: true,
              options: CANDIDATE_SOURCE_OPTIONS,
            },
            {
              name: "referredBy",
              label: "Referred by",
              type: "select",
              options: people.map((person) => ({
                value: person.id,
                label: person.fullName,
              })),
            },
            { name: "notes", label: "Notes", type: "textarea" },
          ]}
          record={{ source: "JOB_BOARD" }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            const added = await api.post<CandidateDetail>(
              `${path}/candidates`,
              blankToNull(values),
            );
            router.push(
              `/platform/recruitment/candidates/${added.candidate.id}`,
            );
          }}
        />
      )}
      {dialog === "cancel" && (
        <RecordDialog
          title={`Cancel ${opening.number}`}
          fields={[
            { name: "note", label: "Why", type: "textarea", required: true },
          ]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/cancel`, {
              note: values.note,
              version: opening.version,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
