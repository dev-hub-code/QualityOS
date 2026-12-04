"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useRef, useState } from "react";
import { joinsLabel, RECRUITMENT, useRecruitmentPeople } from "@/components/platform/recruitment-parts";
import { blankToNull, salesTime, useFailure } from "@/components/platform/sales-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { RecordStep } from "@/components/platform/pipeline-parts";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { indiaToday } from "@/lib/hr";
import {
  CANDIDATE_SOURCE_LABEL,
  MODE_LABEL,
  MODE_OPTIONS,
  MOVE_OPTIONS,
  OFFER_STATUS_LABEL,
  RECOMMENDATION_LABEL,
  RECOMMENDATION_OPTIONS,
  rupees,
  STAGE_LABEL,
} from "@/lib/recruitment";
import type { CandidateDetail, Interview, JobOffer } from "@/lib/types";

type Dialog =
  | { kind: "change" | "move" | "schedule" | "offer" | "employ" }
  | { kind: "scorecard"; interview: Interview }
  | { kind: "settle"; offer: JobOffer; outcome: string };

export default function CandidatePage() {
  const { candidateId } = useParams<{ candidateId: string }>();
  const refresh = useRefresh();
  const works = usePermission("CC_RECRUIT_WORK");
  const manages = usePermission("CC_RECRUIT_MANAGE");
  const employs = usePermission("CC_EMPLOYEE_MANAGE");
  const { failure, attempt } = useFailure();
  const resume = useRef<HTMLInputElement>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const path = `${RECRUITMENT}/candidates/${candidateId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<CandidateDetail>(path) });
  const { data: people = [] } = useRecruitmentPeople(works && dialog?.kind === "schedule");
  if (!data) return <QueryState error={error} />;
  const { candidate, interviews, offers, activity } = data;
  const open = !candidate.closedAt;
  const erased = !!candidate.erasedAt;
  const liveOffer = offers.some((offer) => ["PENDING_APPROVAL", "APPROVED", "ACCEPTED"].includes(offer.status));
  const accepted = offers.find((offer) => offer.status === "ACCEPTED");
  const panelOptions = people.map((person) => ({ value: person.id, label: person.department ? `${person.fullName}, ${person.department}` : person.fullName }));
  const done = async () => {
    await refresh();
  };
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader
        title={candidate.fullName ?? `Erased candidate ${candidate.number}`}
        subtitle={<>{candidate.number} · <RecordLink href={`/platform/recruitment/${candidate.openingId}`}>{candidate.openingTitle}</RecordLink></>}
      >
        <StatusBadge status={candidate.stage} label={STAGE_LABEL[candidate.stage]} />
        {works && open && <Button variant="outline" onClick={() => setDialog({ kind: "move" })}>Move</Button>}
        {works && open && <Button variant="outline" onClick={() => setDialog({ kind: "schedule" })}>Schedule interview</Button>}
        {manages && open && !liveOffer && <Button onClick={() => setDialog({ kind: "offer" })}>Make an offer</Button>}
        {employs && candidate.stage === "HIRED" && !candidate.employeeId && <Button onClick={() => setDialog({ kind: "employ" })}>Make employee</Button>}
      </PageHeader>
      <RecordStep key={candidate.version} pipeline="CANDIDATE" id={candidate.id} works={works} />
      {failure && <p role="alert" className="text-sm text-destructive">{failure}</p>}
      <Section
        title="Candidate"
        action={works && !erased ? <Button size="sm" variant="outline" onClick={() => setDialog({ kind: "change" })}>Change</Button> : undefined}
      >
        {erased ? (
          <p className="text-sm text-muted-foreground">
            Erased on {salesTime(candidate.erasedAt!)}, as HR keeps candidates not hired only for a while. Only the stage and dates remain.
          </p>
        ) : (
          <Details
            items={[
              ["Email", candidate.email ?? "Not recorded"],
              ["Phone", candidate.phone ?? "Not recorded"],
              ["Came from", CANDIDATE_SOURCE_LABEL[candidate.source]],
              ["Referred by", candidate.referredByName ?? "Nobody"],
              ["Added by", candidate.addedBy],
              ["Notes", candidate.notes ?? "None"],
              ...(candidate.closeReason ? [["Why", candidate.closeReason] as [string, string]] : []),
            ]}
          />
        )}
        {!erased && (
          <div className="mt-4 flex flex-wrap items-center gap-3 text-sm">
            {candidate.resumeFileName ? (
              <a className="font-medium text-primary hover:underline" href={`/api/v1${path}/resume`}>
                Download resume ({candidate.resumeFileName})
              </a>
            ) : (
              <span className="text-muted-foreground">No resume yet.</span>
            )}
            {works && (
              <Input
                ref={resume}
                className="max-w-xs"
                type="file"
                aria-label="Add a resume"
                onChange={(event) => {
                  const file = event.target.files?.[0];
                  if (!file) return;
                  const form = new FormData();
                  form.set("file", file);
                  attempt(async () => {
                    try {
                      await api.upload(`${path}/resume`, form);
                      await refresh();
                    } finally {
                      if (resume.current) resume.current.value = "";
                    }
                  });
                }}
              />
            )}
          </div>
        )}
        {candidate.employeeId && (
          <p className="mt-3 text-sm">
            Now an employee. <RecordLink href={`/platform/employees/${candidate.employeeId}`}>Open their record</RecordLink>
          </p>
        )}
      </Section>
      <Section title="Interviews">
        {interviews.length === 0 ? (
          <p className="text-sm text-muted-foreground">None yet.</p>
        ) : (
          <ul aria-label="Interviews" className="space-y-4">
            {interviews.map((interview) => {
              const mine = interview.panel.find((seat) => seat.me);
              const due = mine && !mine.submittedAt && interview.status !== "CANCELLED" && new Date(interview.scheduledAt) <= new Date();
              return (
                <li key={interview.id} className="rounded-xl border p-3">
                  <div className="flex flex-wrap items-center gap-3 text-sm">
                    <span className="font-medium">{interview.round}</span>
                    <span>{MODE_LABEL[interview.mode]}, {salesTime(interview.scheduledAt)}, {interview.durationMinutes} minutes</span>
                    <StatusBadge status={interview.status} />
                    <span className="ml-auto flex gap-2">
                      {due && <Button size="sm" onClick={() => setDialog({ kind: "scorecard", interview })}>Give my scorecard</Button>}
                      {works && interview.status === "SCHEDULED" && (
                        <Button
                          size="sm"
                          variant="ghost"
                          onClick={() =>
                            attempt(async () => {
                              await api.post(`${RECRUITMENT}/interviews/${interview.id}/cancel`, { version: interview.version });
                              await refresh();
                            })
                          }
                        >
                          Cancel {interview.round} interview
                        </Button>
                      )}
                    </span>
                  </div>
                  <ul aria-label={`${interview.round} panel`} className="mt-2 divide-y text-sm">
                    {interview.panel.map((seat) => (
                      <li key={seat.employeeId} className="py-1.5">
                        <span className="font-medium">{seat.employeeName}{seat.me ? " (me)" : ""}</span>
                        {": "}
                        {seat.hidden
                          ? "Scorecard given. Give yours to see it."
                          : seat.submittedAt
                            ? `${seat.rating} of 5, ${RECOMMENDATION_LABEL[seat.recommendation!]}${seat.notes ? `. ${seat.notes}` : ""}`
                            : "No scorecard yet"}
                      </li>
                    ))}
                  </ul>
                </li>
              );
            })}
          </ul>
        )}
      </Section>
      {(manages || offers.length > 0) && (
        <Section title="Offers">
          {offers.length === 0 ? (
            <p className="text-sm text-muted-foreground">None yet.</p>
          ) : (
            <ul aria-label="Offers" className="divide-y text-sm">
              {offers.map((offer) => (
                <li key={offer.id} className="flex flex-wrap items-center gap-3 py-2">
                  <span className="font-medium">{rupees(offer.annualCtc)} a year, {joinsLabel(offer.joinsOn)}</span>
                  <StatusBadge status={offer.status} label={OFFER_STATUS_LABEL[offer.status]} />
                  {offer.requestId && <RecordLink href={`/platform/approvals/${offer.requestId}`}>Approval</RecordLink>}
                  {manages && (
                    <span className="ml-auto flex gap-2">
                      {offer.status === "APPROVED" && (
                        <>
                          <Button size="sm" onClick={() => setDialog({ kind: "settle", offer, outcome: "ACCEPTED" })}>Accepted</Button>
                          <Button size="sm" variant="outline" onClick={() => setDialog({ kind: "settle", offer, outcome: "DECLINED" })}>Declined</Button>
                        </>
                      )}
                      {["APPROVED", "PENDING_APPROVAL"].includes(offer.status) && (
                        <Button size="sm" variant="ghost" onClick={() => setDialog({ kind: "settle", offer, outcome: "WITHDRAWN" })}>Withdraw offer</Button>
                      )}
                    </span>
                  )}
                </li>
              ))}
            </ul>
          )}
        </Section>
      )}
      <Section title="History">
        <ol aria-label="History" className="space-y-2 text-sm">
          {activity.map((entry, index) => (
            <li key={index} className="border-l-2 pl-3">
              <p>{entry.body}</p>
              <p className="text-xs text-muted-foreground">{entry.actor ?? "QualityOS"} · {salesTime(entry.createdAt)}</p>
            </li>
          ))}
        </ol>
      </Section>

      {dialog?.kind === "change" && (
        <RecordDialog
          title={`Change ${candidate.number}`}
          fields={[
            { name: "fullName", label: "Name", required: true },
            { name: "email", label: "Email", type: "email" },
            { name: "phone", label: "Phone" },
            { name: "notes", label: "Notes", type: "textarea" },
          ]}
          record={candidate}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(path, { ...blankToNull(values), version: candidate.version });
            await done();
          }}
        />
      )}
      {dialog?.kind === "move" && (
        <RecordDialog
          title={`Move ${candidate.fullName}`}
          fields={[
            { name: "stage", label: "Stage", type: "select", required: true, options: candidate.stage === "OFFER" ? MOVE_OPTIONS.filter(({ value }) => ["REJECTED", "WITHDRAWN"].includes(value)) : MOVE_OPTIONS },
            { name: "reason", label: "Why (needed to turn down or withdraw)", type: "textarea" },
          ]}
          record={{ stage: candidate.stage === "OFFER" ? "REJECTED" : candidate.stage }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/stage`, { ...blankToNull(values), version: candidate.version });
            await done();
          }}
        />
      )}
      {dialog?.kind === "schedule" && (
        <RecordDialog
          title="Schedule interview"
          fields={[
            { name: "round", label: "Round", required: true },
            { name: "mode", label: "How", type: "select", required: true, options: MODE_OPTIONS },
            { name: "day", label: "Day", type: "date", required: true },
            { name: "time", label: "Time (India)", type: "time", required: true },
            { name: "durationMinutes", label: "Minutes", type: "decimal", whole: true, required: true },
            { name: "first", label: "Interviewer", type: "select", required: true, options: panelOptions },
            { name: "second", label: "Second interviewer", type: "select", options: panelOptions },
            { name: "third", label: "Third interviewer", type: "select", options: panelOptions },
          ]}
          record={{ mode: "VIDEO", day: indiaToday(), durationMinutes: "60" }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/interviews`, {
              round: values.round,
              mode: values.mode,
              scheduledAt: new Date(`${values.day}T${values.time}:00+05:30`).toISOString(),
              durationMinutes: Number(values.durationMinutes),
              panel: [values.first, values.second, values.third].filter(Boolean),
            });
            await done();
          }}
        />
      )}
      {dialog?.kind === "scorecard" && (
        <RecordDialog
          title={`My scorecard: ${dialog.interview.round}`}
          fields={[
            { name: "rating", label: "Rating (1 to 5)", type: "decimal", whole: true, required: true },
            { name: "recommendation", label: "Recommendation", type: "select", required: true, options: RECOMMENDATION_OPTIONS },
            { name: "notes", label: "Notes", type: "textarea" },
          ]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${RECRUITMENT}/interviews/${dialog.interview.id}/scorecard`, { ...blankToNull(values), rating: Number(values.rating) });
            await done();
          }}
        />
      )}
      {dialog?.kind === "offer" && (
        <RecordDialog
          title={`Offer to ${candidate.fullName}`}
          fields={[
            { name: "annualCtc", label: "Pay a year (₹)", type: "decimal", required: true },
            { name: "joinsOn", label: "Joins on", type: "date", required: true },
          ]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/offers`, { annualCtc: Number(values.annualCtc), joinsOn: values.joinsOn });
            await done();
          }}
        />
      )}
      {dialog?.kind === "settle" && (
        <RecordDialog
          title={dialog.outcome === "ACCEPTED" ? "They accepted" : dialog.outcome === "DECLINED" ? "They declined" : "Withdraw the offer"}
          fields={[{ name: "note", label: "Note", type: "textarea" }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${RECRUITMENT}/offers/${dialog.offer.id}/settle`, {
              version: dialog.offer.version,
              outcome: dialog.outcome,
              note: values.note || null,
            });
            await done();
          }}
        />
      )}
      {dialog?.kind === "employ" && (
        <RecordDialog
          title={`Make ${candidate.fullName} an employee`}
          fields={[
            { name: "workEmail", label: "Work email", type: "email", required: true },
            { name: "reason", label: "Note", type: "textarea" },
          ]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/employee`, blankToNull(values));
            await done();
          }}
        />
      )}
      {accepted && !candidate.employeeId && (
        <p className="text-sm text-muted-foreground">
          Accepted, {joinsLabel(accepted.joinsOn)}. {accepted.joinsOn > indiaToday() ? "They become an employee from that day." : "HR can now make them an employee."}
        </p>
      )}
    </div>
  );
}
