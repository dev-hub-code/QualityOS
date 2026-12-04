"use client";

import type { ReactNode } from "react";

const EMPTY = "Nothing to show for this period.";

function ChartTable({ headings, rows }: { headings: string[]; rows: (string | number)[][] }) {
  return (
    <details className="mt-2 text-sm">
      <summary className="cursor-pointer text-muted-foreground">Show as a table</summary>
      <div className="overflow-x-auto">
        <table className="mt-1 w-full text-left">
          <thead>
            <tr>
              {headings.map((heading) => (
                <th key={heading} className="pr-3 font-medium">
                  {heading}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={String(row[0])}>
                {row.map((cell, index) => (
                  <td key={index} className="pr-3">
                    {cell}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  );
}

function Tip({ children }: { children: ReactNode }) {
  return (
    <span
      role="tooltip"
      className="pointer-events-none absolute bottom-full left-1/2 z-10 mb-1 hidden -translate-x-1/2 rounded-md border bg-popover px-2 py-1 text-xs whitespace-nowrap text-popover-foreground shadow group-hover:block group-focus:block"
    >
      {children}
    </span>
  );
}

export interface Series {
  key: string;
  label: string;
}

function monthName(month: string) {
  const [year, number] = month.split("-").map(Number);
  return new Date(year, number - 1).toLocaleString("en-IN", { month: "short" });
}

/**
 * Two series by month. Stacked when they are parts of a whole, with series 1 on the baseline so that it can be
 * compared across months. Side by side when their sum would mean nothing.
 */
export function MonthBars<T extends { month: string }>({
  data,
  series,
  grouped = false,
}: {
  data: T[];
  series: [Series, Series];
  grouped?: boolean;
}) {
  const value = (row: T, key: string) => Number(row[key as keyof T]);
  if (data.every((row) => series.every(({ key }) => value(row, key) === 0))) return <p className="text-sm text-muted-foreground">{EMPTY}</p>;
  const total = (row: T) =>
    grouped
      ? Math.max(value(row, series[0].key), value(row, series[1].key))
      : value(row, series[0].key) + value(row, series[1].key);
  const highest = Math.max(1, ...data.map(total));
  return (
    <div className="viz-root">
      <ul className="mb-2 flex flex-wrap gap-3 text-xs text-muted-foreground" aria-label="Legend">
        {series.map(({ key, label }, index) => (
          <li key={key} className="flex items-center gap-1">
            <span className="size-2.5 rounded-sm" style={{ background: `var(--viz-${index + 1})` }} />
            {label}
          </li>
        ))}
      </ul>
      <div className="flex h-40 items-end gap-2 border-b pt-6">
        {data.map((row) => {
          const [low, high] = series.map(({ key }) => value(row, key));
          return (
            <div
              key={row.month}
              tabIndex={0}
              role="img"
              aria-label={`${row.month}: ${low} ${series[0].label}, ${high} ${series[1].label}`}
              className={`group relative flex h-full max-w-12 min-w-0 flex-1 gap-0.5 outline-none focus-visible:ring-2 ${
                grouped ? "items-end" : "flex-col justify-end"
              }`}
            >
              <Tip>
                {row.month}: {low} {series[0].label.toLowerCase()}, {high} {series[1].label.toLowerCase()}
              </Tip>
              {grouped ? (
                <>
                  <div className="flex-1 rounded-t" style={{ height: `${(low / highest) * 100}%`, background: "var(--viz-1)" }} />
                  <div className="flex-1 rounded-t" style={{ height: `${(high / highest) * 100}%`, background: "var(--viz-2)" }} />
                </>
              ) : (
                <>
                  {high > 0 && (
                    <div className="rounded-t" style={{ height: `${(high / highest) * 100}%`, background: "var(--viz-2)" }} />
                  )}
                  {low > 0 && (
                    <div
                      className={high > 0 ? "" : "rounded-t"}
                      style={{ height: `${(low / highest) * 100}%`, background: "var(--viz-1)" }}
                    />
                  )}
                </>
              )}
            </div>
          );
        })}
      </div>
      <div className="mt-1 flex gap-2 text-xs text-muted-foreground">
        {data.map((row) => (
          <span key={row.month} className="max-w-12 min-w-0 flex-1 truncate text-center">
            {monthName(row.month)}
          </span>
        ))}
      </div>
      <ChartTable
        headings={["Month", series[0].label, series[1].label]}
        rows={data.map((row) => [row.month, value(row, series[0].key), value(row, series[1].key)])}
      />
    </div>
  );
}

export interface Rank {
  label: string;
  value: number;
  /** The figure printed beside the bar. */
  display: string;
  note?: string;
}

/** Horizontal bars, in the order given. A cumulative share is a column beside them, never a second axis. */
export function RankBars({
  rows,
  max,
  headings,
}: {
  rows: Rank[];
  /** Fixed when the bars are percentages, so that a lone 5% does not fill the width. */
  max?: number;
  headings: [string, string];
}) {
  if (rows.length === 0) return <p className="text-sm text-muted-foreground">{EMPTY}</p>;
  const scale = max ?? Math.max(1, ...rows.map((row) => row.value));
  return (
    <div className="viz-root">
      <ul className="space-y-1.5 text-sm">
        {rows.map((row) => (
          <li key={row.label} className="grid grid-cols-[minmax(0,2fr)_minmax(0,3fr)_auto] items-center gap-2">
            <span className="truncate" title={row.label}>
              {row.label}
            </span>
            <div
              tabIndex={0}
              role="img"
              aria-label={`${row.label}: ${row.display}`}
              className="group relative h-3 rounded-r bg-muted outline-none focus-visible:ring-2"
            >
              <Tip>
                {row.label}: {row.display}
                {row.note && `, ${row.note}`}
              </Tip>
              <div
                className="h-full rounded-r"
                style={{ width: `${(row.value / scale) * 100}%`, background: "var(--viz-1)" }}
              />
            </div>
            <span className="text-right text-xs text-muted-foreground tabular-nums">{row.display}</span>
          </li>
        ))}
      </ul>
      <ChartTable
        headings={[...headings, ...(rows.some((row) => row.note) ? ["Detail"] : [])]}
        rows={rows.map((row) => [row.label, row.display, ...(row.note ? [row.note] : [])])}
      />
    </div>
  );
}

/** One figure over time, as a line from its first point to its last. The table beside it carries every value. */
export function TrendLine({ points, headings }: { points: Rank[]; headings: [string, string] }) {
  if (points.length === 0) return <p className="text-sm text-muted-foreground">{EMPTY}</p>;
  const values = points.map(({ value }) => value);
  const top = Math.max(0, ...values);
  const bottom = Math.min(0, ...values);
  const span = top - bottom || 1;
  const x = (index: number) => (points.length === 1 ? 50 : 4 + (index / (points.length - 1)) * 92);
  const y = (value: number) => 36 - ((value - bottom) / span) * 32;
  const line = points.map((point, index) => `${x(index)},${y(point.value)}`).join(" ");
  return (
    <div className="viz-root">
      <svg
        viewBox="0 0 100 40"
        preserveAspectRatio="none"
        className="h-40 w-full border-b"
        role="img"
        aria-label={`${headings[1]} by ${headings[0].toLowerCase()}, from ${points[0].display} to ${points[points.length - 1].display}`}
      >
        <polyline points={line} fill="none" stroke="var(--viz-1)" strokeWidth={2} vectorEffect="non-scaling-stroke" />
        {points.map((point, index) => (
          <circle key={point.label} cx={x(index)} cy={y(point.value)} r={1.2} fill="var(--viz-1)">
            <title>{`${point.label}: ${point.display}`}</title>
          </circle>
        ))}
      </svg>
      <div className="mt-1 flex justify-between text-xs text-muted-foreground">
        <span>{points[0].label}</span>
        {points.length > 1 && <span>{points[points.length - 1].label}</span>}
      </div>
      <ChartTable headings={headings} rows={points.map((point) => [point.label, point.display])} />
    </div>
  );
}

export interface ForecastMark {
  label: string;
  value: number;
  low: number;
  high: number;
  display: string;
}

/**
 * A line of actual figures that carries on, dashed, as a forecast, inside the range it falls in four times out of five.
 * Actual and forecast share one hue: the dash and the legend tell them apart, never color.
 */
export function ForecastLine({
  points,
  ahead,
  headings,
}: {
  points: Rank[];
  ahead: ForecastMark[];
  headings: [string, string];
}) {
  if (points.length === 0 && ahead.length === 0) return <p className="text-sm text-muted-foreground">{EMPTY}</p>;
  const values = [...points.map(({ value }) => value), ...ahead.flatMap(({ low, high }) => [low, high])];
  const top = Math.max(0, ...values);
  const bottom = Math.min(0, ...values);
  const span = top - bottom || 1;
  const count = points.length + ahead.length;
  const x = (index: number) => (count === 1 ? 50 : 4 + (index / (count - 1)) * 92);
  const y = (value: number) => 36 - ((value - bottom) / span) * 32;
  const actual = points.map((point, index) => `${x(index)},${y(point.value)}`).join(" ");
  const start = points.length - 1;
  const last = points[start];
  const dashed = [
    ...(last ? [`${x(start)},${y(last.value)}`] : []),
    ...ahead.map((point, index) => `${x(points.length + index)},${y(point.value)}`),
  ].join(" ");
  const band = [
    ...(last ? [`${x(start)},${y(last.value)}`] : []),
    ...ahead.map((point, index) => `${x(points.length + index)},${y(point.high)}`),
    ...[...ahead].reverse().map((point, index) => `${x(points.length + ahead.length - 1 - index)},${y(point.low)}`),
  ].join(" ");
  const first = points[0] ?? ahead[0];
  const end = ahead[ahead.length - 1] ?? last;
  return (
    <div className="viz-root">
      <svg
        viewBox="0 0 100 40"
        preserveAspectRatio="none"
        className="h-40 w-full border-b"
        role="img"
        aria-label={`${headings[1]} by ${headings[0].toLowerCase()}, from ${first.label} to ${end.label}, the last ${ahead.length} forecast`}
      >
        {ahead.length > 0 && <polygon points={band} fill="var(--viz-1)" fillOpacity={0.14} stroke="none" />}
        {points.length > 1 && (
          <polyline points={actual} fill="none" stroke="var(--viz-1)" strokeWidth={2} vectorEffect="non-scaling-stroke" />
        )}
        {ahead.length > 0 && (
          <polyline
            points={dashed}
            fill="none"
            stroke="var(--viz-1)"
            strokeWidth={2}
            strokeDasharray="5 4"
            vectorEffect="non-scaling-stroke"
          />
        )}
        {points.map((point, index) => (
          <circle key={point.label} cx={x(index)} cy={y(point.value)} r={1.2} fill="var(--viz-1)">
            <title>{`${point.label}: ${point.display}`}</title>
          </circle>
        ))}
        {ahead.map((point, index) => (
          <circle key={`f-${point.label}`} cx={x(points.length + index)} cy={y(point.value)} r={1.2} fill="white" stroke="var(--viz-1)" vectorEffect="non-scaling-stroke">
            <title>{`${point.label} (forecast): ${point.display}`}</title>
          </circle>
        ))}
      </svg>
      <div className="mt-1 flex justify-between text-xs text-muted-foreground">
        <span>{first.label}</span>
        {count > 1 && <span>{end.label}</span>}
      </div>
      <ul className="mt-2 flex flex-wrap gap-4 text-xs text-muted-foreground" aria-label="Legend">
        <li className="flex items-center gap-1.5">
          <svg width="20" height="6" aria-hidden="true"><line x1="0" y1="3" x2="20" y2="3" stroke="var(--viz-1)" strokeWidth={2} /></svg>
          Actual
        </li>
        <li className="flex items-center gap-1.5">
          <svg width="20" height="6" aria-hidden="true"><line x1="0" y1="3" x2="20" y2="3" stroke="var(--viz-1)" strokeWidth={2} strokeDasharray="5 4" /></svg>
          Forecast
        </li>
        <li className="flex items-center gap-1.5">
          <span aria-hidden="true" className="inline-block h-2.5 w-4 rounded-sm" style={{ background: "var(--viz-1)", opacity: 0.25 }} />
          Range, four times out of five
        </li>
      </ul>
    </div>
  );
}

export interface SplitGroup {
  label: string;
  /** One figure for each series, null where the group has none. */
  values: (number | null)[];
}

/**
 * A figure for each group, split by a second column: bars side by side, or one line for each value over time. Each
 * series keeps its slot's hue in a fixed order, at most eight, and is named in the legend; the table carries every value.
 */
export function SplitChart({
  groups,
  series,
  line,
  headings,
  format,
}: {
  groups: SplitGroup[];
  series: string[];
  line: boolean;
  headings: [string, string];
  format: (value: number | null) => string;
}) {
  if (groups.length === 0 || series.length === 0) return <p className="text-sm text-muted-foreground">{EMPTY}</p>;
  const colour = (index: number) => `var(--viz-${Math.min(index, 7) + 1})`;
  const values = groups.flatMap(({ values }) => values.filter((value): value is number => value !== null));
  const top = Math.max(0, ...values);
  const bottom = Math.min(0, ...values);
  const span = top - bottom || 1;
  const describe = (group: SplitGroup) =>
    `${group.label}: ${series.map((name, index) => `${name} ${format(group.values[index])}`).join(", ")}`;
  return (
    <div className="viz-root">
      <ul className="mb-2 flex flex-wrap gap-3 text-xs text-muted-foreground" aria-label="Legend">
        {series.map((name, index) => (
          <li key={`${index}-${name}`} className="flex items-center gap-1">
            <span aria-hidden="true" className="size-2.5 rounded-sm" style={{ background: colour(index) }} />
            {name}
          </li>
        ))}
      </ul>
      {line ? (
        <SplitLines groups={groups} series={series} colour={colour} y={(value) => 36 - ((value - bottom) / span) * 32} headings={headings} format={format} />
      ) : (
        <div className="overflow-x-auto">
          <div className="flex h-40 items-end gap-3 border-b pt-6" style={{ minWidth: `${groups.length * (series.length * 6 + 12)}px` }}>
            {groups.map((group) => (
              <div
                key={group.label}
                tabIndex={0}
                role="img"
                aria-label={describe(group)}
                className="group relative flex h-full min-w-0 flex-1 items-end gap-0.5 outline-none focus-visible:ring-2"
              >
                <Tip>{describe(group)}</Tip>
                {group.values.map((value, index) => (
                  <div
                    key={index}
                    className="min-w-1 flex-1 rounded-t"
                    style={{ height: `${(Math.max(0, value ?? 0) / (top || 1)) * 100}%`, background: colour(index) }}
                  />
                ))}
              </div>
            ))}
          </div>
          <div className="mt-1 flex gap-3 text-xs text-muted-foreground" style={{ minWidth: `${groups.length * (series.length * 6 + 12)}px` }}>
            {groups.map((group) => (
              <span key={group.label} className="min-w-0 flex-1 truncate text-center" title={group.label}>
                {group.label}
              </span>
            ))}
          </div>
        </div>
      )}
      <ChartTable
        headings={[headings[0], ...series]}
        rows={groups.map((group) => [group.label, ...group.values.map(format)])}
      />
    </div>
  );
}

function SplitLines({
  groups,
  series,
  colour,
  y,
  headings,
  format,
}: {
  groups: SplitGroup[];
  series: string[];
  colour: (index: number) => string;
  y: (value: number) => number;
  headings: [string, string];
  format: (value: number | null) => string;
}) {
  const x = (index: number) => (groups.length === 1 ? 50 : 4 + (index / (groups.length - 1)) * 92);
  return (
    <>
      <svg
        viewBox="0 0 100 40"
        preserveAspectRatio="none"
        className="h-40 w-full border-b"
        role="img"
        aria-label={`${headings[1]} by ${headings[0].toLowerCase()}, one line for each of ${series.length} values, from ${groups[0].label} to ${groups[groups.length - 1].label}`}
      >
        {series.map((name, index) => {
          const marks = groups.flatMap((group, at) => {
            const value = group.values[index];
            return value === null ? [] : [{ at, value, label: group.label }];
          });
          return (
            <g key={`${index}-${name}`}>
              {marks.length > 1 && (
                <polyline
                  points={marks.map(({ at, value }) => `${x(at)},${y(value)}`).join(" ")}
                  fill="none"
                  stroke={colour(index)}
                  strokeWidth={2}
                  vectorEffect="non-scaling-stroke"
                />
              )}
              {marks.map(({ at, value, label }) => (
                <circle key={label} cx={x(at)} cy={y(value)} r={1.2} fill={colour(index)}>
                  <title>{`${label}, ${name}: ${format(value)}`}</title>
                </circle>
              ))}
            </g>
          );
        })}
      </svg>
      <div className="mt-1 flex justify-between text-xs text-muted-foreground">
        <span>{groups[0].label}</span>
        {groups.length > 1 && <span>{groups[groups.length - 1].label}</span>}
      </div>
    </>
  );
}
