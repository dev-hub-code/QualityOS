"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { PageHeader, QueryState, Section } from "@/components/records/parts";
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
import { api } from "@/lib/api";
import {
  basisNote,
  formatFigure,
  monthLabel,
  splitMeasures,
  unitKey,
  unitLabel,
} from "@/lib/performance";
import type { PerformanceOverview, PerformanceScorecard } from "@/lib/types";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";
const PATH = "/control-center/performance";

/** Each department's figures month by month: the measures every department has, and its own. */
export default function PerformancePage() {
  const { data, error } = useQuery({
    queryKey: [PATH],
    queryFn: () => api.get<PerformanceOverview>(PATH),
  });
  const [chosen, setChosen] = useState("");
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
                    </TableCell>
                  );
                })}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      <p className="mt-2 text-xs text-muted-foreground">
        A dash: nothing to measure, or the month was not recorded.
      </p>
    </Section>
  );
}
