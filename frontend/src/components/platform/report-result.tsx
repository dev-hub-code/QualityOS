"use client";

import { RankBars, TrendLine } from "@/components/analytics/charts";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { formatCell, points } from "@/lib/datasets";
import type { DatasetReportResult } from "@/lib/types";

/** A report's figures: a chart when it groups and asks for one, and always the table. */
export function ReportResultView({ result }: { result: DatasetReportResult }) {
  const [group, measure] = result.columns;
  const charted = result.grouped && result.chart !== "NONE" && result.rows.length > 0;
  return (
    <div className="space-y-4">
      <p className="text-sm text-muted-foreground">
        {result.sourceRows.toLocaleString("en-IN")} rows of the dataset from {result.from.slice(0, 7)} to{" "}
        {result.to.slice(0, 7)}
        {result.truncated && `. The first ${result.rows.length.toLocaleString("en-IN")} are shown; an export carries them all`}.
      </p>
      {charted &&
        (result.chart === "LINE" ? (
          <TrendLine points={points(result.rows, group.type)} headings={[group.label, measure.label]} />
        ) : (
          <RankBars rows={points(result.rows, group.type).slice(0, 25)} headings={[group.label, measure.label]} />
        ))}
      {result.rows.length === 0 ? (
        <p className="text-sm text-muted-foreground">Nothing matches for this period.</p>
      ) : (
        <div className="max-h-[32rem] overflow-auto">
          <Table aria-label="Report figures">
            <TableHeader>
              <TableRow>
                {result.columns.map((column) => (
                  <TableHead key={column.name} className={column.type === "NUMBER" ? "text-right" : undefined}>
                    {column.label}
                  </TableHead>
                ))}
              </TableRow>
            </TableHeader>
            <TableBody>
              {result.rows.map((row, index) => (
                <TableRow key={index}>
                  {row.map((cell, column) => (
                    <TableCell
                      key={result.columns[column].name}
                      className={result.columns[column].type === "NUMBER" ? "text-right tabular-nums" : undefined}
                    >
                      {formatCell(cell, result.columns[column].type)}
                    </TableCell>
                  ))}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  );
}

/** A month range, the way reports are read: whole months, at most two years. */
export function MonthRange({
  from,
  to,
  onChange,
}: {
  from: string;
  to: string;
  onChange: (range: { from: string; to: string }) => void;
}) {
  return (
    <div className="flex flex-wrap items-end gap-3">
      <label className="space-y-1.5 text-sm">
        <span className="block font-medium">From</span>
        <input
          type="month"
          className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
          value={from}
          max={to}
          onChange={(event) => event.target.value && onChange({ from: event.target.value, to })}
        />
      </label>
      <label className="space-y-1.5 text-sm">
        <span className="block font-medium">To</span>
        <input
          type="month"
          className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
          value={to}
          min={from}
          onChange={(event) => event.target.value && onChange({ from, to: event.target.value })}
        />
      </label>
    </div>
  );
}
