"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { blankToNull, salesTime, useOrganisationOptions } from "@/components/platform/sales-parts";
import { SECURITY, Tabs } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import {
  INCIDENT_CATEGORY_LABEL,
  INCIDENT_CATEGORY_OPTIONS,
  INCIDENT_SEVERITY_LABEL,
  INCIDENT_SEVERITY_OPTIONS,
  INCIDENT_STATUS_LABEL,
} from "@/lib/security";
import type { SecurityIncident } from "@/lib/types";

export default function IncidentsPage() {
  const router = useRouter();
  const views = usePermission("CC_SECURITY_VIEW");
  const works = usePermission("CC_SECURITY_WORK");
  const reads = views || works;
  const organisations = useOrganisationOptions();
  const [view, setView] = useState("OPEN");
  const [search, setSearch] = useState("");
  const [reporting, setReporting] = useState(false);
  const params = new URLSearchParams({ view: reads ? view : "MINE", size: "50", ...(search.trim() && { search: search.trim() }) });
  const path = `${SECURITY}/incidents?${params}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<SecurityIncident>>(path),
    placeholderData: keepPreviousData,
  });
  return (
    <div className="space-y-6">
      <PageHeader
        title="Security incidents"
        subtitle={reads ? "Every incident reported, most severe first." : "Report anything that may put us or a customer at risk. Security takes it from there."}
      >
        <Button onClick={() => setReporting(true)}>Report an incident</Button>
      </PageHeader>
      <Section title={reads ? "Incidents" : "What I reported"}>
        {reads && (
          <Tabs label="Which incidents" tabs={[["OPEN", "Open"], ["MINE", "Mine"], ["ALL", "All"]]} value={view} onChange={setView} />
        )}
        <div className="mb-3 space-y-1.5">
          <Label htmlFor="incident-search">Number or title</Label>
          <Input id="incident-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        {!data ? (
          <QueryState error={error} />
        ) : data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">No incidents.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Incident</TableHead>
                  <TableHead>Severity</TableHead>
                  <TableHead>Kind</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead>Detected</TableHead>
                  <TableHead>Owner</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((incident) => (
                  <TableRow key={incident.id}>
                    <TableCell className="max-w-72 font-medium">
                      <Link href={`/platform/security/incidents/${incident.id}`} className="hover:underline">
                        <span className="mr-2 text-muted-foreground">{incident.number}</span>
                        {incident.title}
                      </Link>
                    </TableCell>
                    <TableCell>{INCIDENT_SEVERITY_LABEL[incident.severity]}</TableCell>
                    <TableCell>{INCIDENT_CATEGORY_LABEL[incident.category]}</TableCell>
                    <TableCell><StatusBadge status={incident.status} label={INCIDENT_STATUS_LABEL[incident.status]} /></TableCell>
                    <TableCell>{salesTime(incident.detectedAt)}</TableCell>
                    <TableCell>{incident.ownerName ?? "Nobody yet"}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      {reporting && (
        <RecordDialog
          title="Report an incident"
          fields={[
            { name: "title", label: "What happened, in a line", required: true },
            { name: "category", label: "Kind", type: "select", required: true, options: INCIDENT_CATEGORY_OPTIONS },
            { name: "severity", label: "How bad", type: "select", required: true, options: INCIDENT_SEVERITY_OPTIONS },
            { name: "description", label: "Details: when, where, who and what you have done", type: "textarea", required: true },
            ...(organisations.length > 0
              ? [{ name: "organisationId", label: "Customer affected, if any", type: "select" as const, options: organisations }]
              : []),
          ]}
          record={{ severity: "SEV3", category: "OTHER" }}
          onClose={() => setReporting(false)}
          onSubmit={async (values) => {
            const created = await api.post<{ incident: SecurityIncident }>(`${SECURITY}/incidents`, blankToNull(values));
            router.push(`/platform/security/incidents/${created.incident.id}`);
          }}
        />
      )}
    </div>
  );
}
