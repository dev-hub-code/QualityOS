"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { ReportBuilder } from "@/components/platform/report-builder";
import { MonthRange, ReportResultView } from "@/components/platform/report-result";
import { ReportScheduleSection } from "@/components/platform/report-schedule";
import { useFailure } from "@/components/platform/sales-parts";
import { PageHeader, QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { ANALYTICS, lastTwelveMonths, monthStart } from "@/lib/datasets";
import type { AnalyticsExport, Dataset, DatasetReportResult, SavedReport } from "@/lib/types";

export default function ReportPage() {
  const { reportId } = useParams<{ reportId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const exports = usePermission("PLATFORM_ANALYTICS_EXPORT");
  const [editing, setEditing] = useState(false);
  const [exporting, setExporting] = useState(false);
  const confirm = useConfirm();
  const [exported, setExported] = useState<AnalyticsExport | null>(null);
  const [range, setRange] = useState(lastTwelveMonths);
  const { failure, attempt } = useFailure();
  const path = `${ANALYTICS}/reports/${reportId}`;
  const { data: report, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SavedReport>(path) });
  const { data: datasets = [] } = useQuery({
    queryKey: [`${ANALYTICS}/datasets`],
    queryFn: () => api.get<Dataset[]>(`${ANALYTICS}/datasets`),
    enabled: editing,
  });
  const query = `from=${monthStart(range.from)}&to=${monthStart(range.to)}`;
  const { data: result, error: resultError } = useQuery({
    queryKey: [path, "result", query],
    queryFn: () => api.get<DatasetReportResult>(`${path}/result?${query}`),
    enabled: Boolean(report?.readable) && !editing,
    placeholderData: keepPreviousData,
  });
  if (!report) return <QueryState error={error} />;

  if (editing) {
    return (
      <div className="max-w-5xl space-y-6">
        <PageHeader title={`Change ${report.name}`}>
          <Button variant="outline" onClick={() => setEditing(false)}>
            Back
          </Button>
        </PageHeader>
        {datasets.length > 0 && (
          <ReportBuilder
            datasets={datasets.filter(({ readable }) => readable)}
            report={report}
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
        title={report.name}
        subtitle={`${report.number} · ${report.datasetName} · ${report.mine ? "Yours" : `By ${report.owner}`}${report.shared ? " · Shared" : ""}${
          report.description ? ` · ${report.description}` : ""
        }`}
      >
        {report.mine && report.readable && (
          <Button variant="outline" onClick={() => setEditing(true)}>
            Change
          </Button>
        )}
        {exports && report.readable && <Button onClick={() => setExporting(true)}>Export CSV</Button>}
        {report.mine && (
          <Button
            variant="ghost"
            onClick={async () => {
              const sure = await confirm({
                title: `Delete ${report.name}?`,
                description: "It is removed for everyone it is shared with. Its exports stay recorded.",
                confirmLabel: "Delete report",
                danger: true,
              });
              if (!sure) return;
              await attempt(async () => {
                await api.delete(`${path}?version=${report.version}`);
                router.push("/platform/reports");
              });
            }}
          >
            Delete
          </Button>
        )}
      </PageHeader>
      {failure && <p className="text-sm text-destructive" role="alert">{failure}</p>}
      {exported && (
        <p className="text-sm" role="status">
          Exported {exported.rows.toLocaleString("en-IN")} rows.{" "}
          <a className="underline underline-offset-4" href={`/api/v1${ANALYTICS}/exports/${exported.id}/file`}>
            Download {exported.fileName}
          </a>{" "}
          — kept for seven days.
        </p>
      )}
      {!report.readable ? (
        <p className="text-sm text-muted-foreground">Its dataset is not open to any of your roles, so it cannot be run for you.</p>
      ) : (
        <Section title="Figures" action={<MonthRange from={range.from} to={range.to} onChange={setRange} />}>
          {result ? <ReportResultView result={result} /> : <QueryState error={resultError} />}
        </Section>
      )}
      <ReportScheduleSection report={report} />
      {exporting && (
        <RecordDialog
          title={`Export ${report.name}`}
          fields={
            report.definition.forecastMonths
              ? [{ name: "includeForecast", label: "Include the forecast, marked as such, with its range", type: "checkbox" }, REASON_FIELD]
              : [REASON_FIELD]
          }
          extra={
            <p className="text-sm text-muted-foreground">
              Every row from {range.from} to {range.to}. The export is recorded with your reason, and the file is kept for seven days.
            </p>
          }
          onClose={() => setExporting(false)}
          onSubmit={async (values) => {
            setExported(
              await api.post<AnalyticsExport>(`${path}/exports`, {
                from: monthStart(range.from),
                to: monthStart(range.to),
                reason: values.reason,
                includeForecast: Boolean(values.includeForecast),
              }),
            );
            await refresh();
          }}
        />
      )}
    </div>
  );
}
