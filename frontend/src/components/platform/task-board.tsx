"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
  MoveDialog,
  type MoveTarget,
  useWorkflows,
} from "@/components/platform/task-parts";
import { QueryState, RecordLink, useAction } from "@/components/records/parts";
import { Badge } from "@/components/ui/badge";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { formatDate } from "@/components/billing/subscription-banner";
import { today } from "@/lib/dates";
import type { BoardCard, TaskBoard as Board, Workflow } from "@/lib/types";
import {
  boardColumns,
  canDrop,
  CATEGORY_LABEL,
  overdue,
  PRIORITY_LABEL,
  ruleFor,
} from "@/lib/work";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

/** What a move from one state to another needs, from the workflow's rules, for the move dialog. */
function targetOf(
  workflow: Workflow,
  fromStateId: string,
  toStateId: string,
): MoveTarget | null {
  const from = workflow.states.find((state) => state.id === fromStateId);
  const to = workflow.states.find((state) => state.id === toStateId);
  if (!from || !to?.id) return null;
  const rule = ruleFor(from, to.code);
  return {
    id: to.id,
    name: to.name,
    noteRequired: rule.noteRequired,
    approvalRule: rule.approvalRuleName ?? null,
  };
}

function Card({
  card,
  workflow,
  onMove,
}: {
  card: BoardCard;
  workflow: Workflow;
  onMove: (card: BoardCard, toStateId: string) => void;
}) {
  const from = workflow.states.find((state) => state.id === card.stateId);
  const late = from ? overdue(card.dueOn, from.category, today()) : false;
  const moves = workflow.states.filter(
    (state) => state.id && canDrop(workflow, card.stateId, state.id),
  );
  return (
    <li
      draggable={!card.waitingFor && moves.length > 0}
      onDragStart={(event) => event.dataTransfer.setData("text/plain", card.id)}
      className="space-y-1 rounded-xl border bg-white/80 p-3 text-sm shadow-sm"
      aria-label={`${card.number} ${card.title}`}
    >
      <RecordLink href={`/platform/tasks/${card.id}`}>{card.title}</RecordLink>
      <div className="flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
        <span>{card.number}</span>
        <Badge
          variant={
            card.priority === "URGENT" || card.priority === "HIGH"
              ? "destructive"
              : "secondary"
          }
        >
          {PRIORITY_LABEL[card.priority]}
        </Badge>
        {card.dueOn && (
          <span>
            due {formatDate(card.dueOn)}
            {late && " (late)"}
          </span>
        )}
      </div>
      {card.assignees.length > 0 && (
        <div className="text-xs">With {card.assignees.join(", ")}</div>
      )}
      {card.waitingFor ? (
        <div className="text-xs font-medium">
          Waiting for approval to move to {card.waitingFor}
        </div>
      ) : (
        moves.length > 0 && (
          <select
            aria-label={`Move ${card.number}`}
            className={`${SELECT_CLASS} h-8 w-full text-xs`}
            value=""
            onChange={(event) =>
              event.target.value && onMove(card, event.target.value)
            }
          >
            <option value="">Move to…</option>
            {moves.map((state) => (
              <option key={state.id} value={state.id}>
                {state.name}
              </option>
            ))}
          </select>
        )
      )}
    </li>
  );
}

/**
 * One workflow's tasks, a column for each state. A card moves by dragging it onto another column, or with its menu;
 * either way the move is checked as on the task's page, and a move needing a note or an approval asks for it first.
 */
export function TaskBoard({ view }: { view: string }) {
  const { data: workflows, error: workflowsError } = useWorkflows();
  const [chosen, setChosen] = useState("");
  const workflowId =
    chosen || workflows?.find((workflow) => workflow.isDefault)?.id || "";
  const path = `/control-center/tasks/board?${new URLSearchParams({ workflowId, view })}`;
  const { data: board, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<Board>(path),
    enabled: Boolean(workflowId),
  });
  const [moving, setMoving] = useState<{
    card: BoardCard;
    target: MoveTarget;
  } | null>(null);
  const [over, setOver] = useState<string | null>(null);
  const { run, message } = useAction();
  if (!workflows) return <QueryState error={workflowsError} />;

  const move = (card: BoardCard, toStateId: string) => {
    if (
      !board ||
      card.waitingFor ||
      !canDrop(board.workflow, card.stateId, toStateId)
    )
      return;
    const target = targetOf(board.workflow, card.stateId, toStateId);
    if (!target) return;
    if (target.noteRequired || target.approvalRule) {
      setMoving({ card, target });
      return;
    }
    run(() =>
      api.post(`/control-center/tasks/${card.id}/move`, {
        version: card.version,
        stateId: toStateId,
      }),
    );
  };

  return (
    <div className="space-y-4">
      <div className="space-y-1.5">
        <Label htmlFor="board-workflow">Workflow</Label>
        <select
          id="board-workflow"
          className={SELECT_CLASS}
          value={workflowId}
          onChange={(event) => setChosen(event.target.value)}
        >
          {workflows.map((workflow) => (
            <option key={workflow.id} value={workflow.id}>
              {workflow.name}
            </option>
          ))}
        </select>
      </div>
      {message && (
        <p role="alert" className="text-sm text-destructive">
          {message}
        </p>
      )}
      {!board ? (
        <QueryState error={error} />
      ) : (
        <>
          {board.truncated && (
            <p className="text-sm text-muted-foreground">
              Showing the first {board.cards.length} tasks. Use the list to see
              the rest.
            </p>
          )}
          <div className="flex gap-3 overflow-x-auto pb-2" aria-label="Board">
            {boardColumns(board.workflow, board.cards).map(
              ({ state, cards }) => (
                <section
                  key={state.id}
                  aria-label={state.name}
                  onDragOver={(event) => {
                    event.preventDefault();
                    setOver(state.id ?? null);
                  }}
                  onDragLeave={() => setOver(null)}
                  onDrop={(event) => {
                    event.preventDefault();
                    setOver(null);
                    const card = board.cards.find(
                      ({ id }) =>
                        id === event.dataTransfer.getData("text/plain"),
                    );
                    if (card && state.id) move(card, state.id);
                  }}
                  className={`w-64 shrink-0 space-y-2 rounded-2xl border p-2 ${over === state.id ? "bg-muted" : "bg-muted/40"}`}
                >
                  <h2 className="flex items-center justify-between px-1 text-sm font-medium">
                    <span>{state.name}</span>
                    <span className="text-xs text-muted-foreground">
                      {CATEGORY_LABEL[state.category]}, {cards.length}
                    </span>
                  </h2>
                  <ul className="space-y-2">
                    {cards.length === 0 && (
                      <li className="px-1 text-xs text-muted-foreground">
                        No tasks.
                      </li>
                    )}
                    {cards.map((card) => (
                      <Card
                        key={card.id}
                        card={card}
                        workflow={board.workflow}
                        onMove={move}
                      />
                    ))}
                  </ul>
                </section>
              ),
            )}
          </div>
          <p className="text-xs text-muted-foreground">
            Finished tasks stay on the board for a fortnight.
          </p>
        </>
      )}
      {moving && (
        <MoveDialog
          taskId={moving.card.id}
          version={moving.card.version}
          target={moving.target}
          onClose={() => setMoving(null)}
        />
      )}
    </div>
  );
}
