"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useFailure } from "@/components/platform/sales-parts";
import { Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { ANALYTICS, scheduleText } from "@/lib/datasets";
import { formatDateTime } from "@/lib/dates";
import type { ReportSchedule, SavedReport } from "@/lib/types";

export const SCHEDULES = `${ANALYTICS}/report-schedules`;

const FREQUENCIES = [
  { value: "WEEKLY", label: "Weekly, on Mondays: the last complete month" },
  { value: "MONTHLY", label: "Monthly, on the 1st" },
];
const MONTHS = Array.from({ length: 12 }, (_, index) => ({
  value: String(index + 1),
  label: index === 0 ? "The last complete month" : `The last ${index + 1} complete months`,
}));

export function useSchedules() {
  return useQuery({ queryKey: [SCHEDULES], queryFn: () => api.get<ReportSchedule[]>(SCHEDULES) });
}

/** Stops one's own schedule, after asking. */
export function useStopSchedule() {
  const confirm = useConfirm();
  const refresh = useRefresh();
  return async (schedule: ReportSchedule, attempt: (work: () => Promise<unknown>) => Promise<void>) => {
    const sure = await confirm({
      title: `Stop your schedule for ${schedule.reportName}?`,
      description: "No more runs are made for you. The exports already made stay recorded.",
      confirmLabel: "Stop schedule",
      danger: true,
    });
    if (!sure) return;
    await attempt(async () => {
      await api.delete(`${SCHEDULES}/${schedule.id}?version=${schedule.version}`);
      await refresh();
    });
  };
}

/**
 * The reader's own schedule for a report: each run exports it for them, with their reason, and tells them it is ready.
 * Only they can subscribe themselves, and only to a report they may export.
 */
export function ReportScheduleSection({ report }: { report: SavedReport }) {
  const exports = usePermission("PLATFORM_ANALYTICS_EXPORT");
  const refresh = useRefresh();
  const { data: schedules = [] } = useSchedules();
  const [editing, setEditing] = useState(false);
  const { failure, attempt } = useFailure();
  const stop = useStopSchedule();
  const mine = schedules.find((schedule) => schedule.mine && schedule.reportId === report.id);
  if (!mine && !(exports && report.readable)) return null;
  return (
    <Section
      title="Schedule"
      action={
        <div className="flex gap-2">
          {exports && report.readable && (
            <Button variant={mine ? "outline" : "default"} onClick={() => setEditing(true)}>
              {!mine ? "Schedule" : mine.status === "PAUSED" ? "Change and resume" : "Change"}
            </Button>
          )}
          {mine && (
            <Button variant="ghost" onClick={() => stop(mine, attempt)}>
              Stop
            </Button>
          )}
        </div>
      }
    >
      {failure && <p className="text-sm text-destructive" role="alert">{failure}</p>}
      {!mine ? (
        <p className="text-sm text-muted-foreground">
          Not scheduled for you. A schedule exports this report for you each week or month, and tells you when its file is
          ready. The email has a link, never the figures.
        </p>
      ) : (
        <div className="space-y-1 text-sm">
          <p>{scheduleText(mine)}.</p>
          {mine.status === "PAUSED" ? (
            <p className="text-destructive" role="status">
              Paused{mine.pausedAt ? ` on ${formatDateTime(mine.pausedAt)}` : ""}: {mine.pausedReason}
            </p>
          ) : (
            <p className="text-muted-foreground">Next run {formatDateTime(mine.nextRunAt)}.</p>
          )}
          <p className="text-muted-foreground">
            {mine.lastRunAt ? `Last run ${formatDateTime(mine.lastRunAt)}; its file is under Exports on the ` : "Its files go under Exports on the "}
            <Link className="underline underline-offset-4" href="/platform/reports">
              Reports page
            </Link>
            . Reason: {mine.reason}
          </p>
        </div>
      )}
      {editing && (
        <RecordDialog
          title={mine ? `Change your schedule for ${report.name}` : `Schedule ${report.name}`}
          fields={[
            { name: "frequency", label: "How often", type: "select", required: true, options: FREQUENCIES },
            { name: "months", label: "Each monthly run covers", type: "select", options: MONTHS },
            { ...REASON_FIELD, label: "Reason, recorded with each export" },
          ]}
          record={{ frequency: mine?.frequency ?? "MONTHLY", months: String(mine?.months ?? 1), reason: mine?.reason ?? "" }}
          extra={
            <p className="text-sm text-muted-foreground">
              Runs at 9:00 am India time, as you: if this report or its dataset stops being open to you, the schedule pauses
              and you are told why.
            </p>
          }
          onClose={() => setEditing(false)}
          onSubmit={async (values) => {
            await api.put<ReportSchedule>(`${ANALYTICS}/reports/${report.id}/schedule`, {
              version: mine?.version ?? null,
              frequency: values.frequency,
              months: values.frequency === "WEEKLY" ? 1 : Number(values.months || 1),
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
