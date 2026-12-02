"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { salesTime } from "@/components/platform/sales-parts";
import { SECURITY, SecurityOwner, Timeline } from "@/components/platform/security-parts";
import { Details, PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import {
  INCIDENT_CATEGORY_LABEL,
  INCIDENT_SEVERITY_LABEL,
  INCIDENT_SEVERITY_OPTIONS,
  INCIDENT_STATUS_LABEL,
  INCIDENT_STATUS_OPTIONS,
} from "@/lib/security";
import type { SecurityActivity, SecurityIncident } from "@/lib/types";

export default function IncidentPage() {
  const { incidentId } = useParams<{ incidentId: string }>();
  const refresh = useRefresh();
  const works = usePermission("CC_SECURITY_WORK");
  const manages = usePermission("CC_SECURITY_MANAGE");
  const [changing, setChanging] = useState(false);
  const path = `${SECURITY}/incidents/${incidentId}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<{ incident: SecurityIncident; activity: SecurityActivity[]; mine: boolean }>(path),
  });
  if (!data) return <QueryState error={error} />;
  const { incident, activity, mine } = data;
  const open = incident.status !== "CLOSED";
  const statuses = manages ? INCIDENT_STATUS_OPTIONS : INCIDENT_STATUS_OPTIONS.filter(({ value }) => value !== "CLOSED");
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={incident.title} subtitle={`${incident.number} · ${INCIDENT_SEVERITY_LABEL[incident.severity]}`}>
        <StatusBadge status={incident.status} label={INCIDENT_STATUS_LABEL[incident.status]} />
      </PageHeader>
      <div className="grid gap-6 md:grid-cols-[2fr_1fr]">
        <Section
          title="Incident"
          action={works && open ? <Button size="sm" variant="outline" onClick={() => setChanging(true)}>Change</Button> : undefined}
        >
          <p className="mb-4 whitespace-pre-wrap text-sm">{incident.description}</p>
          <Details
            items={[
              ["Kind", INCIDENT_CATEGORY_LABEL[incident.category]],
              ["Customer", incident.organisation ?? "None"],
              ["Reported by", incident.reportedByName],
              ["Detected", salesTime(incident.detectedAt)],
              ["Contained", incident.containedAt ? salesTime(incident.containedAt) : "Not yet"],
              ["Resolved", incident.resolvedAt ? salesTime(incident.resolvedAt) : "Not yet"],
              ...(incident.rootCause ? [["Root cause", incident.rootCause] as [string, string]] : []),
              ...(incident.lessons ? [["Lessons", incident.lessons] as [string, string]] : []),
            ]}
          />
        </Section>
        <SecurityOwner path={path} ownerId={incident.ownerId} ownerName={incident.ownerName} open={open} />
      </div>
      <Timeline activity={activity} notePath={open && (works || mine) ? `${path}/notes` : undefined} />
      {changing && (
        <RecordDialog
          title={`Change ${incident.number}`}
          fields={[
            { name: "severity", label: "Severity", type: "select", required: true, options: INCIDENT_SEVERITY_OPTIONS },
            { name: "status", label: "Status", type: "select", required: true, options: statuses },
            { name: "rootCause", label: "Root cause (needed to close)", type: "textarea" },
            { name: "lessons", label: "Lessons learned", type: "textarea" },
          ]}
          record={incident}
          onClose={() => setChanging(false)}
          onSubmit={async (values) => {
            await api.put(path, { ...values, version: incident.version });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
