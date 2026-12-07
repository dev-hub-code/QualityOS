"use client";

import Link from "next/link";
import { useStopSchedule, useSchedules } from "@/components/platform/report-schedule";
import { useFailure } from "@/components/platform/sales-parts";
import { PageHeader, QueryState, Section } from "@/components/records/parts";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { scheduleText } from "@/lib/datasets";
import { formatDateTime } from "@/lib/dates";

/** The reports one is subscribed to; a Super Admin also sees everyone else's. */
export default function ReportSchedulesPage() {
  const { data: schedules, error } = useSchedules();
  const { failure, attempt } = useFailure();
  const stop = useStopSchedule();
  if (!schedules) return <QueryState error={error} />;
  const mine = schedules.filter((schedule) => schedule.mine);
  const others = schedules.filter((schedule) => !schedule.mine);
  const table = (rows: typeof schedules, label: string, own: boolean) => (
    <Table aria-label={label}>
      <TableHeader>
        <TableRow>
          <TableHead>Report</TableHead>
          {!own && <TableHead>Subscriber</TableHead>}
          <TableHead>How often</TableHead>
          <TableHead>Next run</TableHead>
          <TableHead>Status</TableHead>
          {own && <TableHead />}
        </TableRow>
      </TableHeader>
      <TableBody>
        {rows.map((schedule) => (
          <TableRow key={schedule.id}>
            <TableCell>
              <Link className="underline-offset-4 hover:underline" href={`/platform/reports/${schedule.reportId}`}>
                {schedule.reportNumber} {schedule.reportName}
              </Link>
              <span className="block text-xs text-muted-foreground">{schedule.datasetName}</span>
            </TableCell>
            {!own && <TableCell>{schedule.subscriber}</TableCell>}
            <TableCell className="text-sm">{scheduleText(schedule)}</TableCell>
            <TableCell>{schedule.status === "ACTIVE" ? formatDateTime(schedule.nextRunAt) : "—"}</TableCell>
            <TableCell>
              {schedule.status === "ACTIVE" ? (
                <Badge variant="secondary">Active</Badge>
              ) : (
                <>
                  <Badge variant="destructive">Paused</Badge>
                  <span className="mt-1 block text-xs text-muted-foreground">{schedule.pausedReason}</span>
                </>
              )}
            </TableCell>
            {own && (
              <TableCell className="text-right">
                <Button size="sm" variant="ghost" onClick={() => stop(schedule, attempt)}>
                  Stop
                </Button>
              </TableCell>
            )}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader
        title="Report schedules"
        subtitle="Reports exported for you each week or month. Schedule one from its report page."
      />
      {failure && <p className="text-sm text-destructive" role="alert">{failure}</p>}
      <Section title="Yours">
        {mine.length === 0 ? (
          <p className="text-sm text-muted-foreground">You have no report schedules.</p>
        ) : (
          table(mine, "Your schedules", true)
        )}
      </Section>
      {others.length > 0 && <Section title="Everyone else's">{table(others, "Everyone else's schedules", false)}</Section>}
    </div>
  );
}
