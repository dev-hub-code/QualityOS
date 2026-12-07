"use client";

import { useState } from "react";
import { TrendLine } from "@/components/analytics/charts";
import { ConditionsEditor } from "@/components/platform/report-builder";
import { MonthRange } from "@/components/platform/report-result";
import { useFailure } from "@/components/platform/sales-parts";
import { Section } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { ANALYTICS, completeFilters, lastTwelveMonths, monthStart } from "@/lib/datasets";
import type { Dataset, ReportFilter, Segment, SegmentResult } from "@/lib/types";

const SELECT = "h-9 w-full rounded-xl border bg-white/70 px-2 text-sm";

/** How many organisations were in a segment each month, and who they were in the month chosen. */
export function SegmentResultView({ result, onMonth }: { result: SegmentResult; onMonth: (month: string) => void }) {
  return (
    <div className="space-y-4">
      <TrendLine
        points={result.sizes.map(({ month, organisations }) => ({
          label: month,
          value: organisations,
          display: organisations.toLocaleString("en-IN"),
        }))}
        headings={["Month", "Organisations"]}
      />
      <div className="flex flex-wrap items-end gap-3">
        <label className="space-y-1.5 text-sm">
          <span className="block font-medium">Members in</span>
          <select
            className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
            value={result.month}
            onChange={(event) => onMonth(event.target.value)}
          >
            {result.sizes.map(({ month, organisations }) => (
              <option key={month} value={month}>
                {month} ({organisations})
              </option>
            ))}
          </select>
        </label>
      </div>
      {result.members.length === 0 ? (
        <p className="text-sm text-muted-foreground">No organisation was in it in {result.month}.</p>
      ) : (
        <div className="max-h-[28rem] overflow-auto">
          <Table aria-label="Segment members">
            <TableHeader>
              <TableRow>
                <TableHead>Organisation</TableHead>
                <TableHead className="text-right">Rows that meet the conditions</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {result.members.map((member, index) => (
                <TableRow key={`${member.organisation}-${index}`}>
                  <TableCell>{member.organisation}</TableCell>
                  <TableCell className="text-right tabular-nums">{member.rows.toLocaleString("en-IN")}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  );
}

/** Makes or changes a segment: a dataset, and the conditions that put an organisation in it in a month. */
export function SegmentBuilder({
  datasets,
  segment,
  onSaved,
}: {
  /** Those open to the reader. */
  datasets: Dataset[];
  segment?: Segment;
  onSaved: (segment: Segment) => void;
}) {
  const [code, setCode] = useState(segment?.datasetCode ?? datasets[0]?.code ?? "");
  const dataset = datasets.find((candidate) => candidate.code === code);
  const columns = dataset?.columns ?? [];
  const [conditions, setConditions] = useState<ReportFilter[]>(() => segment?.conditions.map((condition) => ({ ...condition })) ?? []);
  const [name, setName] = useState(segment?.name ?? "");
  const [description, setDescription] = useState(segment?.description ?? "");
  const [shared, setShared] = useState(segment?.shared ?? false);
  const [range, setRange] = useState(lastTwelveMonths);
  const [result, setResult] = useState<SegmentResult | null>(null);
  const { failure, attempt } = useFailure();
  const complete = completeFilters(conditions, columns);

  if (!dataset) return <p className="text-sm text-muted-foreground">No dataset is open to you yet. Ask for one on the Datasets page.</p>;

  const preview = (month?: string) =>
    attempt(async () =>
      setResult(
        await api.post<SegmentResult>(`${ANALYTICS}/segments/preview`, {
          datasetCode: code,
          conditions: complete,
          from: monthStart(range.from),
          to: monthStart(range.to),
          ...(month ? { month: monthStart(month) } : {}),
        }),
      ),
    );

  return (
    <div className="space-y-6">
      <Section title="Who is in it">
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="segment-dataset">Dataset</Label>
            <select
              id="segment-dataset"
              className={SELECT}
              value={code}
              disabled={Boolean(segment)}
              onChange={(event) => {
                setCode(event.target.value);
                setConditions([]);
                setResult(null);
              }}
            >
              {datasets.map((candidate) => (
                <option key={candidate.code} value={candidate.code}>
                  {candidate.name}
                </option>
              ))}
            </select>
            <p className="text-xs text-muted-foreground">
              An organisation is in the segment in a month when at least one of its rows that month meets every condition.
            </p>
          </div>
        </div>
        <ConditionsEditor
          legend="Rows where"
          columns={columns}
          filters={conditions}
          onChange={(next) => {
            setConditions(next);
            setResult(null);
          }}
        />
      </Section>

      <Section
        title="Preview"
        action={
          <Button variant="outline" disabled={complete.length === 0} onClick={() => preview()}>
            Preview
          </Button>
        }
      >
        <MonthRange
          from={range.from}
          to={range.to}
          onChange={(next) => {
            setRange(next);
            setResult(null);
          }}
        />
        <div className="mt-4">
          {result ? (
            <SegmentResultView result={result} onMonth={(month) => preview(month)} />
          ) : (
            <p className="text-sm text-muted-foreground">Add a condition and preview to see who is in it.</p>
          )}
        </div>
      </Section>

      <Section title="Save">
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="segment-name">Name</Label>
            <Input id="segment-name" value={name} maxLength={120} onChange={(event) => setName(event.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="segment-description">Description</Label>
            <Input
              id="segment-description"
              value={description}
              maxLength={1000}
              onChange={(event) => setDescription(event.target.value)}
            />
          </div>
        </div>
        <label className="mt-3 flex items-center gap-1.5 text-sm">
          <input type="checkbox" checked={shared} onChange={(event) => setShared(event.target.checked)} />
          Share with everyone the dataset is open to
        </label>
        {failure && (
          <p className="mt-3 text-sm text-destructive" role="alert">
            {failure}
          </p>
        )}
        <Button
          className="mt-4"
          disabled={!name.trim() || complete.length === 0}
          onClick={() =>
            attempt(async () => {
              const body = { name, description, conditions: complete, shared };
              onSaved(
                segment
                  ? await api.put<Segment>(`${ANALYTICS}/segments/${segment.id}`, { ...body, version: segment.version })
                  : await api.post<Segment>(`${ANALYTICS}/segments`, { ...body, datasetCode: code }),
              );
            })
          }
        >
          Save segment
        </Button>
      </Section>
    </div>
  );
}
