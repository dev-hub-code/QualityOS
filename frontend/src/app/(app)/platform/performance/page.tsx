"use client";

import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";
import { Suspense, useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import {
  PageHeader,
  QueryState,
  Section,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { today } from "@/lib/dates";
import {
  basisNote,
  currentTargets,
  formatFigure,
  monthLabel,
  splitMeasures,
  targetMonths,
  targetText,
  unitKey,
  unitLabel,
  upcomingTargets,
} from "@/lib/performance";
import type {
  PerformanceFigure,
  PerformanceMeasure,
  PerformanceOverview,
  PerformanceScorecard,
  PerformanceTarget,
} from "@/lib/types";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";
const PATH = "/control-center/performance";

/** Each department's figures month by month: the measures every department has, and its own, against their targets. */
export default function PerformancePage() {
  return (
    <Suspense>
      <Performance />
    </Suspense>
  );
}

function Performance() {
  // A missed-target notice links here with its department.
  const linked = useSearchParams().get("department") ?? "";
  const { data, error } = useQuery({
    queryKey: [PATH],
    queryFn: () => api.get<PerformanceOverview>(PATH),
  });
  const [chosen, setChosen] = useState(linked);
  const [months, setMonths] = useState<6 | 12>(6);
  if (!data) return <QueryState error={error} />;
  const unit =
    data.units.find((candidate) => unitKey(candidate) === chosen) ??
    data.units[0];
  return (
    <div className="space-y-6">
      <PageHeader
        title="Department performance"
        subtitle="Each complete month as it was recorded early the next month, and this month so far. Figures are for departments and teams, never for a person."
      />
      {!unit ? (
        <p className="text-sm text-muted-foreground">
          Your roles do not show any department&apos;s performance.
        </p>
      ) : (
        <>
          <div className="flex flex-wrap items-end gap-4">
            <div className="space-y-1.5">
              <Label htmlFor="performance-unit">Department or team</Label>
              <select
                id="performance-unit"
                className={SELECT_CLASS}
                value={unitKey(unit)}
                onChange={(event) => setChosen(event.target.value)}
              >
                {data.units.map((candidate) => (
                  <option key={unitKey(candidate)} value={unitKey(candidate)}>
                    {unitLabel(candidate)}
                  </option>
                ))}
              </select>
            </div>
            <div className="flex gap-1" role="group" aria-label="Months shown">
              {([6, 12] as const).map((value) => (
                <Button
                  key={value}
                  variant={months === value ? "default" : "outline"}
                  aria-pressed={months === value}
                  onClick={() => setMonths(value)}
                >
                  {value} months
                </Button>
              ))}
            </div>
          </div>
          <Scorecard
            departmentId={unit.departmentId}
            teamId={unit.teamId}
            months={months}
          />
          {!unit.teamId && (
            <Targets
              departmentId={unit.departmentId}
              departmentCode={unit.departmentCode}
              measures={data.measures}
            />
          )}
        </>
      )}
    </div>
  );
}

function Scorecard({
  departmentId,
  teamId,
  months,
}: {
  departmentId: string;
  teamId: string | null;
  months: number;
}) {
  const query = new URLSearchParams({
    months: String(months),
    ...(teamId ? { teamId } : {}),
  });
  const path = `${PATH}/departments/${departmentId}?${query}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PerformanceScorecard>(path),
  });
  if (!data) return <QueryState error={error} />;
  const { common, own } = splitMeasures(data.lines);
  return (
    <>
      <Measures
        title="Work and decisions"
        lines={common}
        months={data.months}
      />
      {own.length > 0 && (
        <Measures
          title={`${data.unit.departmentName}'s own`}
          lines={own}
          months={data.months}
        />
      )}
    </>
  );
}

function Measures({
  title,
  lines,
  months,
}: {
  title: string;
  lines: PerformanceScorecard["lines"];
  months: string[];
}) {
  return (
    <Section title={title}>
      <div className="overflow-x-auto">
        <Table aria-label={title}>
          <TableHeader>
            <TableRow>
              <TableHead className="min-w-56">Measure</TableHead>
              {months.map((month, index) => (
                <TableHead key={month} className="text-right">
                  {monthLabel(month)}
                  {index === months.length - 1 && (
                    <span className="block text-xs font-normal">so far</span>
                  )}
                </TableHead>
              ))}
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map(({ measure, figures }) => (
              <TableRow key={measure.code}>
                <TableCell>
                  <div className="font-medium">{measure.name}</div>
                  <div className="text-xs text-muted-foreground">
                    {measure.description}{" "}
                    {measure.better === "LOWER"
                      ? "Lower is better."
                      : "Higher is better."}
                  </div>
                </TableCell>
                {months.map((month) => {
                  const figure = figures.find(
                    (candidate) => candidate.month === month,
                  );
                  const note = figure ? basisNote(figure) : null;
                  return (
                    <TableCell key={month} className="text-right tabular-nums">
                      {figure ? formatFigure(measure.unit, figure.value) : "–"}
                      {note && (
                        <span className="block text-xs text-muted-foreground">
                          {note}
                        </span>
                      )}
                      {figure && <Against measure={measure} figure={figure} />}
                    </TableCell>
                  );
                })}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      <p className="mt-2 text-xs text-muted-foreground">
        A dash: nothing to measure, or the month was not recorded. A complete
        month keeps the target it had; this month&apos;s is as it stands so far.
      </p>
    </Section>
  );
}

/** A figure against its target, said in words so that it never rests on colour alone. */
function Against({
  measure,
  figure,
}: {
  measure: PerformanceMeasure;
  figure: PerformanceFigure;
}) {
  if (!figure.targetComparison) return null;
  const target = targetText(
    measure.unit,
    figure.targetComparison,
    figure.targetValue,
  );
  if (figure.met === null) {
    return (
      <span className="block text-xs text-muted-foreground">
        target {target}
      </span>
    );
  }
  return (
    <span
      className={`block text-xs font-medium ${figure.met ? "text-emerald-700" : "text-destructive"}`}
    >
      {figure.met ? "✓ met" : "✗ missed"}
      {figure.soFar && " so far"}, {target}
    </span>
  );
}

/**
 * A department's targets: the one in force for each measure, and those set to start later. Whoever sets targets, and is
 * not in the department, sets one from this month or a later one, with a reason.
 */
function Targets({
  departmentId,
  departmentCode,
  measures,
}: {
  departmentId: string;
  departmentCode: string;
  measures: PerformanceMeasure[];
}) {
  const refresh = useRefresh();
  const sets = usePermission("CC_PERFORMANCE_MANAGE");
  const [setting, setSetting] = useState<PerformanceMeasure | null>(null);
  const path = `${PATH}/departments/${departmentId}/targets`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PerformanceTarget[]>(path),
  });
  const month = today().slice(0, 7);
  const own = measures.filter(
    (measure) =>
      measure.departmentCode === null ||
      measure.departmentCode === departmentCode,
  );
  return (
    <Section title="Targets">
      <p className="mb-3 text-sm text-muted-foreground">
        A target is set by someone outside the department, from this month or a
        later one. When a complete month misses one, the department&apos;s head
        and whoever sets targets are told.
      </p>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <Table aria-label="Targets">
          <TableHeader>
            <TableRow>
              <TableHead>Measure</TableHead>
              <TableHead>This month</TableHead>
              <TableHead>Coming</TableHead>
              <TableHead />
            </TableRow>
          </TableHeader>
          <TableBody>
            {own.map((measure) => {
              const mine = data.filter(
                (target) => target.measureCode === measure.code,
              );
              const current = currentTargets(mine, month).get(measure.code);
              return (
                <TableRow key={measure.code}>
                  <TableCell className="font-medium">{measure.name}</TableCell>
                  <TableCell>
                    {targetText(
                      measure.unit,
                      current?.comparison ?? null,
                      current?.value ?? null,
                    )}
                    {current && current.comparison !== "NONE" && (
                      <span className="block text-xs text-muted-foreground">
                        set by {current.setBy}: {current.reason}
                      </span>
                    )}
                  </TableCell>
                  <TableCell>
                    {upcomingTargets(mine, month).map((target) => (
                      <span key={target.fromMonth} className="block">
                        from {monthLabel(target.fromMonth)},{" "}
                        {targetText(
                          measure.unit,
                          target.comparison,
                          target.value,
                        )}
                      </span>
                    ))}
                  </TableCell>
                  <TableCell className="text-right">
                    {sets && (
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setSetting(measure)}
                      >
                        Set target for {measure.name}
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      )}
      {setting && (
        <RecordDialog
          title={`Target for ${setting.name}`}
          fields={[
            {
              name: "comparison",
              label: "Target",
              type: "select",
              required: true,
              options: [
                { value: "AT_LEAST", label: "At least" },
                { value: "AT_MOST", label: "At most" },
                { value: "NONE", label: "No target" },
              ],
            },
            {
              name: "value",
              label: setting.unit === "PERCENT" ? "Figure (%)" : "Figure",
              type: "decimal",
            },
            {
              name: "fromMonth",
              label: "From",
              type: "select",
              required: true,
              options: targetMonths(today()).map((value) => ({
                value,
                label: monthLabel(value),
              })),
            },
            REASON_FIELD,
          ]}
          record={{
            comparison: setting.better === "LOWER" ? "AT_MOST" : "AT_LEAST",
            fromMonth: month,
          }}
          onClose={() => setSetting(null)}
          onSubmit={async (values) => {
            const none = values.comparison === "NONE";
            await api.put(path, {
              measureCode: setting.code,
              comparison: values.comparison,
              value: none || values.value === "" ? null : Number(values.value),
              fromMonth: values.fromMonth,
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
