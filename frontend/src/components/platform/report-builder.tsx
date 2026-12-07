"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { MonthRange, ReportResultView } from "@/components/platform/report-result";
import { useFailure } from "@/components/platform/sales-parts";
import { Section } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import {
  ANALYTICS,
  canForecast,
  definitionOf,
  type Draft,
  draftOf,
  lastTwelveMonths,
  MEASURE_LABEL,
  monthStart,
  isSegmentOp,
  needsValue,
  OP_LABEL,
  opsForColumn,
} from "@/lib/datasets";
import type {
  Dataset,
  DatasetColumn,
  DatasetReportResult,
  FilterOp,
  MeasureFn,
  ReportChart,
  ReportFilter,
  SavedReport,
  Segment,
} from "@/lib/types";

const SELECT = "h-9 w-full rounded-xl border bg-white/70 px-2 text-sm";

/**
 * Makes or changes a report: a dataset, the rows it keeps, and either the columns to show or a figure for each value of
 * one column. Preview runs it without saving.
 */
export function ReportBuilder({
  datasets,
  report,
  onSaved,
}: {
  /** Those open to the reader. */
  datasets: Dataset[];
  report?: SavedReport;
  onSaved: (report: SavedReport) => void;
}) {
  const [code, setCode] = useState(report?.datasetCode ?? datasets[0]?.code ?? "");
  const dataset = datasets.find((candidate) => candidate.code === code);
  const columns = dataset?.columns ?? [];
  const [draft, setDraft] = useState<Draft>(() => draftOf(report?.definition, columns));
  const [name, setName] = useState(report?.name ?? "");
  const [description, setDescription] = useState(report?.description ?? "");
  const [shared, setShared] = useState(report?.shared ?? false);
  const [range, setRange] = useState(lastTwelveMonths);
  const [result, setResult] = useState<DatasetReportResult | null>(null);
  const { failure, attempt } = useFailure();
  const { data: segments = [] } = useQuery({
    queryKey: [`${ANALYTICS}/segments`],
    queryFn: () => api.get<Segment[]>(`${ANALYTICS}/segments`),
  });
  const change = (part: Partial<Draft>) => {
    setDraft((current) => ({ ...current, ...part }));
    setResult(null);
  };
  const typeOf = (column: string) => columns.find(({ name }) => name === column)?.type ?? "TEXT";
  const numbers = columns.filter(({ type }) => type === "NUMBER");
  const definition = definitionOf(draft, columns);

  if (!dataset) return <p className="text-sm text-muted-foreground">No dataset is open to you yet. Ask for one on the Datasets page.</p>;

  return (
    <div className="space-y-6">
      <Section title="What it shows">
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="report-dataset">Dataset</Label>
            <select
              id="report-dataset"
              className={SELECT}
              value={code}
              disabled={Boolean(report)}
              onChange={(event) => {
                const next = datasets.find((candidate) => candidate.code === event.target.value);
                setCode(event.target.value);
                setDraft(draftOf(undefined, next?.columns ?? []));
                setResult(null);
              }}
            >
              {datasets.map((candidate) => (
                <option key={candidate.code} value={candidate.code}>
                  {candidate.name}
                </option>
              ))}
            </select>
            <p className="text-xs text-muted-foreground">{dataset.grain}.</p>
          </div>
          <fieldset className="space-y-1.5">
            <legend className="text-sm font-medium">Show</legend>
            <div className="flex gap-4 pt-1 text-sm">
              <label className="flex items-center gap-1.5">
                <input type="radio" name="report-mode" checked={draft.mode === "ROWS"} onChange={() => change({ mode: "ROWS" })} />
                Each row
              </label>
              <label className="flex items-center gap-1.5">
                <input
                  type="radio"
                  name="report-mode"
                  checked={draft.mode === "GROUPED"}
                  onChange={() => change({ mode: "GROUPED", chart: draft.chart === "NONE" ? "BAR" : draft.chart })}
                />
                A figure for each value of a column
              </label>
            </div>
          </fieldset>
        </div>

        {draft.mode === "ROWS" ? (
          <fieldset className="mt-4">
            <legend className="mb-1 text-sm font-medium">Columns</legend>
            <div className="grid gap-1 sm:grid-cols-3">
              {columns.map((column) => (
                <label key={column.name} className="flex items-center gap-1.5 text-sm" title={column.description}>
                  <input
                    type="checkbox"
                    checked={draft.columns.includes(column.name)}
                    onChange={(event) =>
                      change({
                        columns: event.target.checked
                          ? [...draft.columns, column.name]
                          : draft.columns.filter((name) => name !== column.name),
                      })
                    }
                  />
                  {column.label}
                </label>
              ))}
            </div>
          </fieldset>
        ) : (
          <div className="mt-4 grid gap-4 sm:grid-cols-4">
            <div className="space-y-1.5">
              <Label htmlFor="report-group">For each</Label>
              <select
                id="report-group"
                className={SELECT}
                value={draft.groupBy}
                onChange={(event) =>
                  change({ groupBy: event.target.value, splitBy: draft.splitBy === event.target.value ? "" : draft.splitBy })
                }
              >
                {columns.map((column) => (
                  <option key={column.name} value={column.name}>
                    {column.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="report-split">Split by</Label>
              <select id="report-split" className={SELECT} value={draft.splitBy} onChange={(event) => change({ splitBy: event.target.value })}>
                <option value="">Nothing</option>
                {columns
                  .filter(({ name }) => name !== draft.groupBy)
                  .map((column) => (
                    <option key={column.name} value={column.name}>
                      {column.label}
                    </option>
                  ))}
              </select>
              {draft.splitBy && <p className="text-xs text-muted-foreground">A chart shows the seven largest values and the rest together.</p>}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="report-measure">Figure</Label>
              <select
                id="report-measure"
                className={SELECT}
                value={draft.fn}
                onChange={(event) => {
                  const fn = event.target.value as MeasureFn;
                  change({ fn, measureColumn: fn === "COUNT" ? "" : draft.measureColumn || numbers[0]?.name || "" });
                }}
              >
                {(Object.keys(MEASURE_LABEL) as MeasureFn[])
                  .filter((fn) => fn === "COUNT" || numbers.length > 0)
                  .map((fn) => (
                    <option key={fn} value={fn}>
                      {MEASURE_LABEL[fn]}
                    </option>
                  ))}
              </select>
            </div>
            {draft.fn !== "COUNT" && (
              <div className="space-y-1.5">
                <Label htmlFor="report-measure-column">Of</Label>
                <select
                  id="report-measure-column"
                  className={SELECT}
                  value={draft.measureColumn}
                  onChange={(event) => change({ measureColumn: event.target.value })}
                >
                  {numbers.map((column) => (
                    <option key={column.name} value={column.name}>
                      {column.label}
                    </option>
                  ))}
                </select>
              </div>
            )}
            <div className="space-y-1.5">
              <Label htmlFor="report-chart">Chart</Label>
              <select id="report-chart" className={SELECT} value={draft.chart} onChange={(event) => change({ chart: event.target.value as ReportChart })}>
                <option value="NONE">Table only</option>
                <option value="BAR">Bars</option>
                {["MONTH", "DATE"].includes(typeOf(draft.groupBy)) && <option value="LINE">Line over time</option>}
              </select>
            </div>
            {canForecast(draft, columns) && (
              <div className="space-y-1.5">
                <Label htmlFor="report-forecast">Forecast</Label>
                <select
                  id="report-forecast"
                  className={SELECT}
                  value={draft.forecastMonths}
                  onChange={(event) => change({ forecastMonths: Number(event.target.value) })}
                >
                  <option value={0}>None</option>
                  {Array.from({ length: 12 }, (_, index) => index + 1).map((months) => (
                    <option key={months} value={months}>
                      The next {months === 1 ? "month" : `${months} months`}
                    </option>
                  ))}
                </select>
                <p className="text-xs text-muted-foreground">A straight line through at least six complete months.</p>
              </div>
            )}
          </div>
        )}

        <ConditionsEditor
          legend="Keep only rows where"
          columns={columns}
          filters={draft.filters}
          segments={segments.filter(({ readable }) => readable)}
          onChange={(filters) => change({ filters })}
        />
      </Section>

      <Section
        title="Preview"
        action={
          <Button
            variant="outline"
            onClick={() =>
              attempt(async () =>
                setResult(
                  await api.post<DatasetReportResult>(`${ANALYTICS}/preview`, {
                    datasetCode: code,
                    definition,
                    from: monthStart(range.from),
                    to: monthStart(range.to),
                  }),
                ),
              )
            }
          >
            Preview
          </Button>
        }
      >
        <MonthRange from={range.from} to={range.to} onChange={(next) => { setRange(next); setResult(null); }} />
        <div className="mt-4">{result ? <ReportResultView result={result} /> : <p className="text-sm text-muted-foreground">Preview to see the figures.</p>}</div>
      </Section>

      <Section title="Save">
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="report-name">Name</Label>
            <Input id="report-name" value={name} maxLength={120} onChange={(event) => setName(event.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="report-description">Description</Label>
            <Input id="report-description" value={description} maxLength={1000} onChange={(event) => setDescription(event.target.value)} />
          </div>
        </div>
        <label className="mt-3 flex items-center gap-1.5 text-sm">
          <input type="checkbox" checked={shared} onChange={(event) => setShared(event.target.checked)} />
          Share with everyone the dataset is open to
        </label>
        {failure && <p className="mt-3 text-sm text-destructive" role="alert">{failure}</p>}
        <Button
          className="mt-4"
          disabled={!name.trim()}
          onClick={() =>
            attempt(async () => {
              const body = { name, description, definition, shared };
              onSaved(
                report
                  ? await api.put<SavedReport>(`${ANALYTICS}/reports/${report.id}`, { ...body, version: report.version })
                  : await api.post<SavedReport>(`${ANALYTICS}/reports`, { ...body, datasetCode: code }),
              );
            })
          }
        >
          Save report
        </Button>
      </Section>
    </div>
  );
}

/**
 * Conditions on a dataset's columns. Given segments, the organisation can also be put in or out of one of them.
 */
export function ConditionsEditor({
  legend,
  columns,
  filters,
  segments = [],
  onChange,
}: {
  legend: string;
  columns: readonly DatasetColumn[];
  filters: ReportFilter[];
  segments?: Segment[];
  onChange: (filters: ReportFilter[]) => void;
}) {
  const typeOf = (column: string) => columns.find(({ name }) => name === column)?.type ?? "TEXT";
  const opsOf = (column: string) => opsForColumn(column, typeOf(column), segments.length > 0);
  return (
    <fieldset className="mt-4 space-y-2">
      <legend className="mb-1 text-sm font-medium">{legend}</legend>
      {filters.map((filter, index) => {
        const type = typeOf(filter.column);
        const set = (part: Partial<ReportFilter>) =>
          onChange(filters.map((current, at) => (at === index ? { ...current, ...part } : current)));
        return (
          <div key={index} className="flex flex-wrap items-center gap-2">
            <select
              aria-label={`Condition ${index + 1} column`}
              className={`${SELECT} w-auto`}
              value={filter.column}
              onChange={(event) => set({ column: event.target.value, op: opsOf(event.target.value)[0], value: "" })}
            >
              {columns.map((column) => (
                <option key={column.name} value={column.name}>
                  {column.label}
                </option>
              ))}
            </select>
            <select
              aria-label={`Condition ${index + 1} comparison`}
              className={`${SELECT} w-auto`}
              value={filter.op}
              onChange={(event) => {
                const op = event.target.value as FilterOp;
                set(isSegmentOp(op) !== isSegmentOp(filter.op) ? { op, value: "" } : { op });
              }}
            >
              {opsOf(filter.column).map((op) => (
                <option key={op} value={op}>
                  {OP_LABEL[op]}
                </option>
              ))}
            </select>
            {needsValue(filter.op) &&
              (isSegmentOp(filter.op) ? (
                <select
                  aria-label={`Condition ${index + 1} segment`}
                  className={`${SELECT} w-auto`}
                  value={filter.value ?? ""}
                  onChange={(event) => set({ value: event.target.value })}
                >
                  <option value="">Choose a segment</option>
                  {segments.map((segment) => (
                    <option key={segment.id} value={segment.id}>
                      {segment.number} {segment.name}
                    </option>
                  ))}
                </select>
              ) : type === "BOOLEAN" ? (
                <select
                  aria-label={`Condition ${index + 1} value`}
                  className={`${SELECT} w-auto`}
                  value={filter.value ?? ""}
                  onChange={(event) => set({ value: event.target.value })}
                >
                  <option value="">Choose</option>
                  <option value="true">Yes</option>
                  <option value="false">No</option>
                </select>
              ) : (
                <Input
                  aria-label={`Condition ${index + 1} value`}
                  className="w-48"
                  type={type === "MONTH" ? "month" : type === "DATE" ? "date" : type === "NUMBER" ? "number" : "text"}
                  value={filter.value ?? ""}
                  onChange={(event) => set({ value: event.target.value })}
                />
              ))}
            <Button size="sm" variant="ghost" onClick={() => onChange(filters.filter((_, at) => at !== index))}>
              Remove
            </Button>
          </div>
        );
      })}
      <Button
        size="sm"
        variant="outline"
        onClick={() => onChange([...filters, { column: columns[0].name, op: opsOf(columns[0].name)[0], value: "" }])}
      >
        Add a condition
      </Button>
    </fieldset>
  );
}
