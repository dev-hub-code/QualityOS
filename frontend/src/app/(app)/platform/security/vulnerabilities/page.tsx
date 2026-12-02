"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { blankToNull } from "@/components/platform/sales-parts";
import { SECURITY, Tabs } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { indiaToday } from "@/lib/hr";
import {
  dueLabel,
  SOURCE_OPTIONS,
  VULNERABILITY_SEVERITY_LABEL,
  VULNERABILITY_SEVERITY_OPTIONS,
  VULNERABILITY_STATUS_LABEL,
} from "@/lib/security";
import type { Vulnerability, VulnerabilityPolicy } from "@/lib/types";

function Deadlines() {
  const refresh = useRefresh();
  const sets = usePermission("CC_SECURITY_POLICY_MANAGE");
  const [editing, setEditing] = useState<VulnerabilityPolicy | null>(null);
  const { data, error } = useQuery({
    queryKey: [`${SECURITY}/policies`],
    queryFn: () => api.get<VulnerabilityPolicy[]>(`${SECURITY}/policies`),
  });
  return (
    <Section title="Deadlines to fix">
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul aria-label="Deadlines" className="divide-y text-sm">
          {data.map((policy) => (
            <li key={policy.severity} className="flex items-center gap-3 py-2">
              <span className="w-24 font-medium">{VULNERABILITY_SEVERITY_LABEL[policy.severity]}</span>
              <span className="flex-1">{policy.fixDays} days from when it is found</span>
              {sets && (
                <Button size="sm" variant="ghost" onClick={() => setEditing(policy)}>
                  Change {VULNERABILITY_SEVERITY_LABEL[policy.severity].toLowerCase()}
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      <p className="mt-3 text-xs text-muted-foreground">A change applies to vulnerabilities found or re-graded from now on.</p>
      {editing && (
        <RecordDialog
          title={`Days to fix a ${VULNERABILITY_SEVERITY_LABEL[editing.severity].toLowerCase()} vulnerability`}
          fields={[{ name: "fixDays", label: "Days", type: "decimal", whole: true, required: true }, REASON_FIELD]}
          record={{ fixDays: String(editing.fixDays) }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            await api.put(`${SECURITY}/policies/${editing.severity}`, {
              fixDays: Number(values.fixDays),
              reason: values.reason,
              version: editing.version,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

export default function VulnerabilitiesPage() {
  const router = useRouter();
  const works = usePermission("CC_SECURITY_WORK");
  const today = indiaToday();
  const [view, setView] = useState("OPEN");
  const [search, setSearch] = useState("");
  const [recording, setRecording] = useState(false);
  const params = new URLSearchParams({ view, size: "50", ...(search.trim() && { search: search.trim() }) });
  const path = `${SECURITY}/vulnerabilities?${params}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<Vulnerability>>(path),
    placeholderData: keepPreviousData,
  });
  return (
    <div className="space-y-6">
      <PageHeader title="Vulnerabilities" subtitle="Each is due by its severity. Missing a deadline tells the owner and whoever sets the deadlines.">
        {works && <Button onClick={() => setRecording(true)}>Record vulnerability</Button>}
      </PageHeader>
      <Section title="Vulnerabilities">
        <Tabs
          label="Which vulnerabilities"
          tabs={[["OPEN", "Open"], ["MINE", "Mine"], ["OVERDUE", "Late"], ["ALL", "All"]]}
          value={view}
          onChange={setView}
        />
        <div className="mb-3 space-y-1.5">
          <Label htmlFor="vulnerability-search">Number, title or what is affected</Label>
          <Input id="vulnerability-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        {!data ? (
          <QueryState error={error} />
        ) : data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">No vulnerabilities.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Vulnerability</TableHead>
                  <TableHead>Severity</TableHead>
                  <TableHead>Affects</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead>Deadline</TableHead>
                  <TableHead>Owner</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((vulnerability) => {
                  const open = ["OPEN", "IN_PROGRESS"].includes(vulnerability.status);
                  return (
                    <TableRow key={vulnerability.id}>
                      <TableCell className="max-w-72 font-medium">
                        <Link href={`/platform/security/vulnerabilities/${vulnerability.id}`} className="hover:underline">
                          <span className="mr-2 text-muted-foreground">{vulnerability.number}</span>
                          {vulnerability.title}
                        </Link>
                      </TableCell>
                      <TableCell>{VULNERABILITY_SEVERITY_LABEL[vulnerability.severity]}</TableCell>
                      <TableCell>{vulnerability.asset}</TableCell>
                      <TableCell>
                        <StatusBadge status={vulnerability.status} label={VULNERABILITY_STATUS_LABEL[vulnerability.status]} />
                      </TableCell>
                      <TableCell className={vulnerability.overdue ? "font-medium text-destructive" : undefined}>
                        {formatCalendarDay(vulnerability.dueOn)}
                        {open && <span className="block text-xs">{dueLabel(vulnerability.dueOn, today)}</span>}
                      </TableCell>
                      <TableCell>{vulnerability.ownerName ?? "Nobody yet"}</TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      <Deadlines />
      {recording && (
        <RecordDialog
          title="Record vulnerability"
          fields={[
            { name: "title", label: "Title", required: true },
            { name: "severity", label: "Severity", type: "select", required: true, options: VULNERABILITY_SEVERITY_OPTIONS },
            { name: "cvss", label: "CVSS score (0 to 10)", type: "decimal" },
            { name: "asset", label: "What is affected", required: true },
            { name: "source", label: "Found by", type: "select", required: true, options: SOURCE_OPTIONS },
            { name: "foundOn", label: "Found on", type: "date" },
            { name: "description", label: "Details", type: "textarea" },
          ]}
          record={{ severity: "MEDIUM", source: "SCAN", foundOn: today }}
          onClose={() => setRecording(false)}
          onSubmit={async (values) => {
            const created = await api.post<{ vulnerability: Vulnerability }>(`${SECURITY}/vulnerabilities`, blankToNull(values));
            router.push(`/platform/security/vulnerabilities/${created.vulnerability.id}`);
          }}
        />
      )}
    </div>
  );
}
