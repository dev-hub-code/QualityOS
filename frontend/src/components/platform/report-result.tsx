"use client";

import { ForecastLine, RankBars, TrendLine } from "@/components/analytics/charts";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { backtestText, forecastMarks, formatCell, points } from "@/lib/datasets";
import type { DatasetReportResult } from "@/lib/types";

/** A report's figures: a chart when it groups and asks for one, and always the table. */
export function ReportResultView({ result }: { result: DatasetReportResult }) {
  const [group, measure] = result.columns;
  const forecast = result.forecast;
  const ahead = forecast && forecast.points.length > 0 ? forecast.points : [];
  const charted = result.grouped && result.chart !== "NONE" && (result.rows.length > 0 || ahead.length > 0);
  return (
    <div className="space-y-4">
      <p className="text-sm text-muted-foreground">
        {result.sourceRows.toLocaleString("en-IN")} rows of the dataset from {result.from.slice(0, 7)} to{" "}
        {result.to.slice(0, 7)}
        {result.truncated && `. The first ${result.rows.length.toLocaleString("en-IN")} are shown; an export carries them all`}.
      </p>
      {forecast && <ForecastNote forecast={forecast} />}
      {charted &&
        (result.chart === "LINE" && ahead.length > 0 ? (
          <ForecastLine
            points={points(result.rows.filter(([month]) => month !== null && month !== ""), group.type)}
            ahead={forecastMarks(forecast!)}
            headings={[group.label, measure.label]}
          />
        ) : result.chart === "LINE" ? (
          <TrendLine points={points(result.rows, group.type)} headings={[group.label, measure.label]} />
        ) : (
          <RankBars rows={points(result.rows, group.type).slice(0, 25)} headings={[group.label, measure.label]} />
        ))}
      {result.rows.length === 0 && ahead.length === 0 ? (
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
                {ahead.length > 0 && <TableHead className="text-right">Forecast range (80%)</TableHead>}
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
                  {ahead.length > 0 && <TableCell />}
                </TableRow>
              ))}
              {ahead.map((point) => (
                <TableRow key={`forecast-${point.month}`} className="text-muted-foreground">
                  <TableCell>
                    {point.month} <span className="ml-1 rounded bg-muted px-1.5 py-0.5 text-xs">Forecast</span>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{formatCell(point.value, "NUMBER")}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {formatCell(point.low, "NUMBER")} to {formatCell(point.high, "NUMBER")}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  );
}

/** What the forecast is drawn from and how far to trust it, or why there is none. */
function ForecastNote({ forecast }: { forecast: NonNullable<DatasetReportResult["forecast"]> }) {
  if (forecast.note) {
    return (
      <p className="text-sm text-muted-foreground" role="status">
        {forecast.note}
      </p>
    );
  }
  return (
    <p className="text-sm text-muted-foreground">
      Forecast for {forecast.months} {forecast.months === 1 ? "month" : "months"}: a straight line through the {forecast.basedOn}{" "}
      complete months from {forecast.firstMonth} to {forecast.lastMonth}, with the range it falls in four times out of five.{" "}
      {backtestText(forecast)}
      {forecast.partialMonth && ` ${forecast.partialMonth} is not over yet: it is shown, not used.`}
    </p>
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
