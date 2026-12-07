"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import {
  QueryState,
  Section,
  useAction,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import {
  columnOf,
  pipelineColumns,
  stepsByStatus,
  type PipelineColumn,
} from "@/lib/pipelines";
import type {
  PipelineBoardData,
  PipelineCard,
  PipelineKind,
  PipelineStage,
  RecordPlace,
} from "@/lib/types";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

const base = (pipeline: PipelineKind) =>
  `/control-center/pipelines/${pipeline}`;

export const usePipelineStages = (pipeline: PipelineKind) =>
  useQuery({
    queryKey: [`${base(pipeline)}/stages`],
    queryFn: () => api.get<PipelineStage[]>(`${base(pipeline)}/stages`),
  });

/**
 * The steps within each open status, for whoever manages them: added, renamed, reordered, switched off (its records
 * move to the next step) or, when nothing is at it, removed. Every change needs a reason.
 */
export function PipelineSteps({
  pipeline,
  statuses,
  manage,
  title,
  intro,
}: {
  pipeline: PipelineKind;
  statuses: readonly (readonly [string, string])[];
  manage: boolean;
  title: string;
  intro: string;
}) {
  const refresh = useRefresh();
  const { data, error } = usePipelineStages(pipeline);
  const [editing, setEditing] = useState<{
    status: string;
    stage?: PipelineStage;
    position?: number;
  } | null>(null);
  const [removing, setRemoving] = useState<PipelineStage | null>(null);
  const path = `${base(pipeline)}/stages`;
  const save = async (
    stage: PipelineStage,
    change: Partial<PipelineStage> & { reason: string },
  ) => {
    await api.put(`${path}/${stage.id}`, {
      version: stage.version,
      name: change.name ?? stage.name,
      position: change.position ?? stage.position,
      active: change.active ?? stage.active,
      reason: change.reason,
    });
    await refresh();
  };
  return (
    <Section title={title}>
      <p className="mb-3 text-sm text-muted-foreground">{intro}</p>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <div className="space-y-4">
          {stepsByStatus(statuses, data).map(({ status, label, steps }) => (
            <div
              key={status}
              role="group"
              aria-label={`Steps of ${label}`}
              className="space-y-2"
            >
              <div className="flex items-center justify-between">
                <h3 className="text-sm font-medium">{label}</h3>
                {manage && (
                  <Button
                    size="sm"
                    variant="outline"
                    onClick={() => setEditing({ status })}
                    disabled={steps.length >= 10}
                  >
                    Add a step to {label}
                  </Button>
                )}
              </div>
              {steps.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No steps: {label} is one step.
                </p>
              ) : (
                <ol className="space-y-1 text-sm">
                  {steps.map((stage, index) => (
                    <li
                      key={stage.id}
                      className="flex flex-wrap items-center gap-2"
                    >
                      <span
                        className={
                          stage.active
                            ? ""
                            : "text-muted-foreground line-through"
                        }
                      >
                        {index + 1}. {stage.name}
                      </span>
                      <span className="text-xs text-muted-foreground">
                        {stage.active ? `${stage.records} now` : "switched off"}
                      </span>
                      {manage && (
                        <span className="ml-auto flex gap-1">
                          <Button
                            size="sm"
                            variant="ghost"
                            onClick={() => setEditing({ status, stage })}
                          >
                            Change {stage.name}
                          </Button>
                          {stage.records === 0 && (
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() => setRemoving(stage)}
                            >
                              Remove {stage.name}
                            </Button>
                          )}
                        </span>
                      )}
                    </li>
                  ))}
                </ol>
              )}
            </div>
          ))}
        </div>
      )}
      {editing && (
        <RecordDialog
          title={
            editing.stage
              ? `Change ${editing.stage.name}`
              : `Add a step to ${statuses.find(([value]) => value === editing.status)?.[1]}`
          }
          fields={[
            { name: "name", label: "Name", required: true },
            {
              name: "position",
              label: "Place (1 is first)",
              type: "decimal",
              whole: true,
            },
            ...(editing.stage
              ? [{ name: "active", label: "In use", type: "checkbox" as const }]
              : []),
            REASON_FIELD,
          ]}
          record={
            editing.stage
              ? {
                  name: editing.stage.name,
                  position: String(editing.stage.position),
                  active: editing.stage.active,
                }
              : {}
          }
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            const position = values.position
              ? Number(values.position)
              : undefined;
            if (editing.stage) {
              await save(editing.stage, {
                name: String(values.name),
                position,
                active: Boolean(values.active),
                reason: String(values.reason),
              });
            } else {
              await api.post(path, {
                status: editing.status,
                name: values.name,
                position,
                reason: values.reason,
              });
              await refresh();
            }
          }}
        />
      )}
      {removing && (
        <RecordDialog
          title={`Remove ${removing.name}`}
          fields={[REASON_FIELD]}
          onClose={() => setRemoving(null)}
          onSubmit={async (values) => {
            const query = new URLSearchParams({
              version: String(removing.version),
              reason: String(values.reason),
            });
            await api.delete(`${path}/${removing.id}?${query}`);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

/** A record's step within its status, and, for whoever works on it, a choice of the status's other steps. */
export function RecordStep({
  pipeline,
  id,
  works,
}: {
  pipeline: PipelineKind;
  id: string;
  works: boolean;
}) {
  const path = `${base(pipeline)}/records/${id}`;
  const { data } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<RecordPlace>(path),
  });
  const { run, pending, message } = useAction();
  if (!data || !data.open || data.choices.length === 0) return null;
  return (
    <div className="flex flex-wrap items-center gap-2 text-sm">
      <label htmlFor={`step-${id}`} className="text-muted-foreground">
        Step
      </label>
      {works ? (
        <select
          id={`step-${id}`}
          className={SELECT_CLASS}
          value={data.stageId ?? ""}
          disabled={pending}
          onChange={(event) =>
            run(() =>
              api.put(path, {
                version: data.version,
                status: data.status,
                stageId: event.target.value,
              }),
            )
          }
        >
          {data.choices.map((choice) => (
            <option key={choice.id} value={choice.id}>
              {choice.name}
            </option>
          ))}
        </select>
      ) : (
        <strong>{data.stageName}</strong>
      )}
      {message && (
        <span role="alert" className="text-destructive">
          {message}
        </span>
      )}
    </div>
  );
}

function Card({
  card,
  columns,
  href,
  works,
  onMove,
  money,
}: {
  card: PipelineCard;
  columns: PipelineColumn[];
  href: string;
  works: boolean;
  onMove: (card: PipelineCard, column: PipelineColumn) => void;
  money: (value: number) => string;
}) {
  const here = columnOf(columns, card);
  return (
    <li
      draggable={works}
      onDragStart={(event) => event.dataTransfer.setData("text/plain", card.id)}
      className="space-y-1 rounded-xl border bg-white/80 p-3 text-sm shadow-sm"
      aria-label={`${card.number} ${card.title ?? ""}`}
    >
      <Link
        href={href}
        className="font-medium text-primary underline-offset-4 hover:underline"
      >
        {card.title ?? card.number}
      </Link>
      <div className="text-xs text-muted-foreground">
        {card.number}
        {card.detail && `, ${card.detail}`}
      </div>
      {(card.value !== null || card.ownerName) && (
        <div className="text-xs">
          {card.value !== null && money(card.value)}
          {card.ownerName && `, ${card.ownerName}`}
        </div>
      )}
      {works && (
        <select
          aria-label={`Move ${card.number}`}
          className={`${SELECT_CLASS} h-8 w-full text-xs`}
          value=""
          onChange={(event) => {
            const column = columns.find(
              ({ key }) => key === event.target.value,
            );
            if (column) onMove(card, column);
          }}
        >
          <option value="">Move to…</option>
          {columns
            .filter((column) => column.key !== here?.key)
            .map((column) => (
              <option key={column.key} value={column.key}>
                {column.stageId
                  ? `${column.statusLabel}: ${column.label}`
                  : column.label}
              </option>
            ))}
        </select>
      )}
    </li>
  );
}

/**
 * A pipeline's open records, a column for each step, or for a status without steps. A card moves by dragging it or
 * with its menu; a change of status follows the record's own rules, which the server applies and explains if it refuses.
 */
export function PipelineBoard({
  pipeline,
  statuses,
  query,
  works,
  hrefOf,
  money = (value) => String(value),
  empty,
}: {
  pipeline: PipelineKind;
  statuses: readonly (readonly [string, string])[];
  query: Record<string, string>;
  works: boolean;
  hrefOf: (card: PipelineCard) => string;
  money?: (value: number) => string;
  empty: string;
}) {
  const path = `${base(pipeline)}/board?${new URLSearchParams(query)}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PipelineBoardData>(path),
  });
  const { run, message } = useAction();
  const [over, setOver] = useState<string | null>(null);
  if (!data) return <QueryState error={error} />;
  const columns = pipelineColumns(statuses, data.stages);
  const move = (card: PipelineCard, column: PipelineColumn) =>
    run(() =>
      api.put(`${base(pipeline)}/records/${card.id}`, {
        version: card.version,
        status: column.status,
        stageId: column.stageId,
      }),
    );
  return (
    <div className="space-y-3">
      {message && (
        <p role="alert" className="text-sm text-destructive">
          {message}
        </p>
      )}
      {data.truncated && (
        <p className="text-sm text-muted-foreground">
          Showing the first {data.cards.length}. Use the list to see the rest.
        </p>
      )}
      {data.cards.length === 0 && (
        <p className="text-sm text-muted-foreground">{empty}</p>
      )}
      <div className="flex gap-3 overflow-x-auto pb-2" aria-label="Board">
        {columns.map((column) => {
          const cards = data.cards.filter(
            (card) => columnOf(columns, card)?.key === column.key,
          );
          return (
            <section
              key={column.key}
              aria-label={
                column.stageId
                  ? `${column.statusLabel}: ${column.label}`
                  : column.label
              }
              onDragOver={(event) => {
                if (!works) return;
                event.preventDefault();
                setOver(column.key);
              }}
              onDragLeave={() => setOver(null)}
              onDrop={(event) => {
                event.preventDefault();
                setOver(null);
                const card = data.cards.find(
                  ({ id }) => id === event.dataTransfer.getData("text/plain"),
                );
                if (card && columnOf(columns, card)?.key !== column.key)
                  move(card, column);
              }}
              className={`w-60 shrink-0 space-y-2 rounded-2xl border p-2 ${over === column.key ? "bg-muted" : "bg-muted/40"}`}
            >
              <h2 className="px-1 text-sm font-medium">
                {column.label}
                <span className="block text-xs font-normal text-muted-foreground">
                  {column.stageId ? `${column.statusLabel}, ` : ""}
                  {cards.length}
                </span>
              </h2>
              <ul className="space-y-2">
                {cards.map((card) => (
                  <Card
                    key={card.id}
                    card={card}
                    columns={columns}
                    href={hrefOf(card)}
                    works={works}
                    onMove={move}
                    money={money}
                  />
                ))}
              </ul>
            </section>
          );
        })}
      </div>
    </div>
  );
}
