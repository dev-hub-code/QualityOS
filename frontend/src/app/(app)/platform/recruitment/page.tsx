"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { PipelineSteps } from "@/components/platform/pipeline-parts";
import { blankToNull } from "@/components/platform/sales-parts";
import {
  OpeningsTable,
  RECRUITMENT,
  Retention,
  useRecruitmentPeople,
} from "@/components/platform/recruitment-parts";
import { Tabs } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { CANDIDATE_STATUSES } from "@/lib/pipelines";
import type { Department, Opening } from "@/lib/types";

export default function OpeningsPage() {
  const router = useRouter();
  const raises = usePermission("CC_RECRUIT_MANAGE");
  const setsSteps = usePermission("CC_RECRUIT_SETTINGS");
  const [view, setView] = useState("ACTIVE");
  const [raising, setRaising] = useState(false);
  const path = `${RECRUITMENT}/openings?view=${view}&size=100`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<Opening>>(path),
    placeholderData: keepPreviousData,
  });
  const { data: departments = [] } = useQuery({
    queryKey: ["/control-center/departments"],
    queryFn: () => api.get<Department[]>("/control-center/departments"),
    enabled: raises,
  });
  const { data: people = [] } = useRecruitmentPeople(raises);
  return (
    <div className="space-y-6">
      <PageHeader
        title="Openings"
        subtitle="Each opening is approved by HR before anyone is added to it."
      >
        {raises && (
          <Button onClick={() => setRaising(true)}>Raise an opening</Button>
        )}
      </PageHeader>
      <Section title="Openings">
        <Tabs
          label="Which openings"
          tabs={[
            ["ACTIVE", "Active"],
            ["ALL", "All"],
          ]}
          value={view}
          onChange={setView}
        />
        {!data ? (
          <QueryState error={error} />
        ) : (
          <OpeningsTable openings={data.items} />
        )}
      </Section>
      <Retention />
      <PipelineSteps
        pipeline="CANDIDATE"
        statuses={CANDIDATE_STATUSES}
        manage={setsSteps}
        title="Hiring steps"
        intro="Steps of your own within a stage, such as a phone call and a take-home task within Screening. A candidate entering a stage starts at its first step. Offers and hiring still follow the stage."
      />
      {raising && (
        <RecordDialog
          title="Raise an opening"
          fields={[
            { name: "title", label: "Role", required: true },
            {
              name: "departmentId",
              label: "Department",
              type: "select",
              required: true,
              options: departments
                .filter((department) => department.active)
                .map((department) => ({
                  value: department.id,
                  label: department.name,
                })),
            },
            {
              name: "hiringManagerId",
              label: "Hiring manager",
              type: "select",
              options: people.map((person) => ({
                value: person.id,
                label: person.department
                  ? `${person.fullName}, ${person.department}`
                  : person.fullName,
              })),
            },
            {
              name: "headcount",
              label: "How many",
              type: "decimal",
              whole: true,
              required: true,
            },
            {
              name: "budgetMin",
              label: "Budget from (₹ a year)",
              type: "decimal",
            },
            {
              name: "budgetMax",
              label: "Budget up to (₹ a year)",
              type: "decimal",
              required: true,
            },
            {
              name: "description",
              label: "Why, and what they will do",
              type: "textarea",
            },
          ]}
          record={{ headcount: "1" }}
          onClose={() => setRaising(false)}
          onSubmit={async (values) => {
            const opening = await api.post<Opening>(`${RECRUITMENT}/openings`, {
              ...blankToNull(values),
              headcount: Number(values.headcount),
            });
            router.push(`/platform/recruitment/${opening.id}`);
          }}
        />
      )}
    </div>
  );
}
