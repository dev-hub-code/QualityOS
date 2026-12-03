"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { salesTime } from "@/components/platform/sales-parts";
import { PageHeader, QueryState, Section } from "@/components/records/parts";
import { buttonVariants } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { ANALYTICS } from "@/lib/datasets";
import type { AnalyticsExport, SavedReport } from "@/lib/types";

export default function ReportsPage() {
  const exports = usePermission("PLATFORM_ANALYTICS_EXPORT");
  const { data: reports, error } = useQuery({
    queryKey: [`${ANALYTICS}/reports`],
    queryFn: () => api.get<SavedReport[]>(`${ANALYTICS}/reports`),
  });
  const { data: files = [] } = useQuery({
    queryKey: [`${ANALYTICS}/exports`],
    queryFn: () => api.get<AnalyticsExport[]>(`${ANALYTICS}/exports`),
    enabled: exports,
  });
  return (
    <div className="space-y-6">
      <PageHeader title="Reports" subtitle="Saved views of the datasets open to you. Yours, and those others share.">
        <Link className={buttonVariants()} href="/platform/reports/new">
          New report
        </Link>
      </PageHeader>
      {!reports ? (
        <QueryState error={error} />
      ) : reports.length === 0 ? (
        <p className="text-sm text-muted-foreground">No reports yet.</p>
      ) : (
        <div className="overflow-x-auto">
          <Table aria-label="Reports">
            <TableHeader>
              <TableRow>
                <TableHead>Report</TableHead>
                <TableHead>Dataset</TableHead>
                <TableHead>Made by</TableHead>
                <TableHead>Changed</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {reports.map((report) => (
                <TableRow key={report.id}>
                  <TableCell>
                    <Link className="font-medium underline-offset-4 hover:underline" href={`/platform/reports/${report.id}`}>
                      {report.name}
                    </Link>
                    <div className="text-xs text-muted-foreground">
                      {report.number}
                      {report.shared && " · Shared"}
                      {!report.readable && " · Its dataset is not open to you"}
                    </div>
                  </TableCell>
                  <TableCell>{report.datasetName}</TableCell>
                  <TableCell>{report.mine ? "You" : report.owner}</TableCell>
                  <TableCell>{salesTime(report.updatedAt)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {exports && files.length > 0 && (
        <Section title="Exports">
          <p className="mb-3 text-sm text-muted-foreground">Every export is recorded. Its file can be downloaded by whoever made it for seven days.</p>
          <div className="overflow-x-auto">
            <Table aria-label="Exports">
              <TableHeader>
                <TableRow>
                  <TableHead>Report</TableHead>
                  <TableHead>Period</TableHead>
                  <TableHead>By</TableHead>
                  <TableHead>Why</TableHead>
                  <TableHead className="text-right">Rows</TableHead>
                  <TableHead>File</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {files.map((file) => (
                  <TableRow key={file.id}>
                    <TableCell>{file.reportName ?? file.datasetName}</TableCell>
                    <TableCell>
                      {file.from.slice(0, 7)} to {file.to.slice(0, 7)}
                    </TableCell>
                    <TableCell>
                      {file.mine ? "You" : file.exportedBy}, {salesTime(file.createdAt)}
                    </TableCell>
                    <TableCell className="whitespace-normal">{file.reason}</TableCell>
                    <TableCell className="text-right tabular-nums">{file.rows.toLocaleString("en-IN")}</TableCell>
                    <TableCell>
                      {file.available && file.mine ? (
                        <a className="underline-offset-4 hover:underline" href={`/api/v1${ANALYTICS}/exports/${file.id}/file`}>
                          Download
                        </a>
                      ) : file.available ? (
                        `Until ${salesTime(file.expiresAt)}`
                      ) : (
                        "Erased"
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </Section>
      )}
    </div>
  );
}
