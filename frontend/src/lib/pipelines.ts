import type { PipelineCard, PipelineStage } from "@/lib/types";

/** A board column: a step of a status, or the status itself when it has no steps. */
export interface PipelineColumn {
  key: string;
  status: string;
  stageId: string | null;
  label: string;
  statusLabel: string;
}

/** The board's columns, status by status in their order, each status's active steps in theirs. */
export function pipelineColumns(
  statuses: readonly (readonly [string, string])[],
  stages: readonly PipelineStage[],
): PipelineColumn[] {
  return statuses.flatMap(([status, statusLabel]): PipelineColumn[] => {
    const steps = stages
      .filter((stage) => stage.status === status && stage.active)
      .sort((a, b) => a.position - b.position);
    if (steps.length === 0)
      return [
        { key: status, status, stageId: null, label: statusLabel, statusLabel },
      ];
    return steps.map((stage) => ({
      key: stage.id,
      status,
      stageId: stage.id,
      label: stage.name,
      statusLabel,
    }));
  });
}

/** The column a card is in: its step's, or its status's when it has no step. */
export function columnOf(
  columns: readonly PipelineColumn[],
  card: Pick<PipelineCard, "status" | "stageId">,
) {
  return (
    columns.find(
      (column) => column.stageId !== null && column.stageId === card.stageId,
    ) ??
    columns.find(
      (column) => column.status === card.status && column.stageId === null,
    ) ??
    columns.find((column) => column.status === card.status)
  );
}

/** Each status's steps, in order, for the settings. */
export function stepsByStatus(
  statuses: readonly (readonly [string, string])[],
  stages: readonly PipelineStage[],
) {
  return statuses.map(([status, label]) => ({
    status,
    label,
    steps: stages
      .filter((stage) => stage.status === status)
      .sort((a, b) => a.position - b.position),
  }));
}

/** The open statuses each pipeline's steps can be within, with their names. */
export const DEAL_STATUSES = [
  ["PROSPECTING", "Prospecting"],
  ["DEMO", "Demo"],
  ["PROPOSAL", "Proposal"],
  ["NEGOTIATION", "Negotiation"],
] as const;

export const CANDIDATE_STATUSES = [
  ["APPLIED", "Applied"],
  ["SCREENING", "Screening"],
  ["INTERVIEW", "Interview"],
  ["OFFER", "Offer"],
] as const;
