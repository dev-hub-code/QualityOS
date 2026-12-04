"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { useRouter } from "next/navigation";
import { useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import type { PersonOption, Task, TaskPlace, Workflow } from "@/lib/types";
import {
  fromPlaceValue,
  placeChoices,
  placeValue,
  PRIORITY_OPTIONS,
} from "@/lib/work";

export const usePlaces = (enabled = true) =>
  useQuery({
    queryKey: ["/control-center/task-places"],
    queryFn: () => api.get<TaskPlace[]>("/control-center/task-places"),
    enabled,
  });

export const useWorkflows = () =>
  useQuery({
    queryKey: ["/control-center/workflows"],
    queryFn: () => api.get<Workflow[]>("/control-center/workflows"),
  });

/** Chooses people by name. Those chosen stay listed, so a search never hides who is on the task. */
export function PeoplePicker({
  chosen,
  onChange,
}: {
  chosen: { id: string; name: string }[];
  onChange: (people: { id: string; name: string }[]) => void;
}) {
  const [search, setSearch] = useState("");
  const { data: found = [] } = useQuery({
    queryKey: ["/control-center/task-people", search],
    queryFn: () =>
      api.get<PersonOption[]>(
        `/control-center/task-people?q=${encodeURIComponent(search)}`,
      ),
  });
  const ids = new Set(chosen.map(({ id }) => id));
  const toggle = (person: { id: string; name: string }) =>
    onChange(
      ids.has(person.id)
        ? chosen.filter(({ id }) => id !== person.id)
        : [...chosen, person],
    );
  return (
    <fieldset className="space-y-2">
      <legend className="text-sm font-medium">People on it</legend>
      {chosen.length > 0 && (
        <ul className="flex flex-wrap gap-1.5" aria-label="Chosen">
          {chosen.map((person) => (
            <li key={person.id}>
              <button
                type="button"
                className="rounded-full bg-secondary px-2.5 py-0.5 text-xs"
                aria-label={`Remove ${person.name}`}
                onClick={() => toggle(person)}
              >
                {person.name} ×
              </button>
            </li>
          ))}
        </ul>
      )}
      <Label htmlFor="people-search" className="sr-only">
        Find people
      </Label>
      <Input
        id="people-search"
        placeholder="Find people by name"
        value={search}
        onChange={(event) => setSearch(event.target.value)}
      />
      <div className="max-h-40 space-y-1 overflow-y-auto">
        {found
          .filter(({ id }) => !ids.has(id))
          .map((person) => (
            <label key={person.id} className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                onChange={() =>
                  toggle({ id: person.id, name: person.fullName })
                }
              />
              {person.fullName}
              {person.departmentName && (
                <span className="text-muted-foreground">
                  ({person.departmentName})
                </span>
              )}
            </label>
          ))}
      </div>
    </fieldset>
  );
}

const baseFields = (places: TaskPlace[]): FieldDef[] => [
  { name: "title", label: "Title", required: true },
  { name: "description", label: "Description", type: "textarea" },
  {
    name: "priority",
    label: "Priority",
    type: "select",
    required: true,
    options: PRIORITY_OPTIONS,
  },
  {
    name: "place",
    label: "Department and team",
    type: "select",
    options: placeChoices(places),
  },
  { name: "dueOn", label: "Due", type: "date" },
];

/** Starts a task, and opens it. */
export function NewTaskDialog({ onClose }: { onClose: () => void }) {
  const router = useRouter();
  const { data: places } = usePlaces();
  const { data: workflows } = useWorkflows();
  const [people, setPeople] = useState<{ id: string; name: string }[]>([]);
  if (!places || !workflows) return null;
  const offered = workflows.filter(({ active }) => active);
  return (
    <RecordDialog
      title="New task"
      fields={[
        ...baseFields(places),
        {
          name: "workflowId",
          label: "Workflow",
          type: "select",
          required: true,
          options: offered.map((workflow) => ({
            value: workflow.id,
            label: workflow.departmentName
              ? `${workflow.name} (${workflow.departmentName} only)`
              : workflow.name,
          })),
        },
      ]}
      record={{
        priority: "MEDIUM",
        workflowId: offered.find(({ isDefault }) => isDefault)?.id,
      }}
      extra={<PeoplePicker chosen={people} onChange={setPeople} />}
      onClose={onClose}
      onSubmit={async ({ place, ...values }) => {
        const task = await api.post<Task>("/control-center/tasks", {
          ...values,
          ...fromPlaceValue(place),
          assigneeIds: people.map(({ id }) => id),
        });
        router.push(`/platform/tasks/${task.id}`);
      }}
    />
  );
}

/**
 * Changes a task's fields against the version it was read at. If someone else saved first, the dialog stays open
 * with what was typed, and says so: nothing is saved over them, and nothing typed is lost.
 */
export function EditTaskDialog({
  task,
  onClose,
  onSaved,
}: {
  task: Task;
  onClose: () => void;
  onSaved: () => Promise<unknown>;
}) {
  const manages = usePermission("CC_TASK_MANAGE");
  const creates = usePermission("CC_TASK_CREATE");
  const { data: places } = usePlaces(manages || creates);
  const fields = baseFields(places ?? []).filter(
    ({ name }) => places || name !== "place",
  );
  return (
    <RecordDialog
      title={`Change ${task.number}`}
      fields={fields}
      record={{ ...task, place: placeValue(task.departmentId, task.teamId) }}
      onClose={onClose}
      onSubmit={async ({ place, ...values }) => {
        await api.put(`/control-center/tasks/${task.id}`, {
          ...values,
          ...(places
            ? fromPlaceValue(place)
            : { departmentId: task.departmentId, teamId: task.teamId }),
          version: task.version,
        });
        await onSaved();
      }}
    />
  );
}

/** What a move needs, enough to ask for it: a note, or an approval it then waits for. */
export interface MoveTarget {
  id: string;
  name: string;
  noteRequired: boolean;
  approvalRule: string | null;
}

/**
 * Moves a task, or asks for the move's approval. A move needing approval leaves the task where it is until the
 * request is decided.
 */
export function MoveDialog({
  taskId,
  version,
  target,
  onClose,
}: {
  taskId: string;
  version: number;
  target: MoveTarget;
  onClose: () => void;
}) {
  const refresh = useRefresh();
  return (
    <RecordDialog
      title={
        target.approvalRule
          ? `Ask to move to ${target.name}`
          : `Move to ${target.name}`
      }
      fields={[
        {
          name: "note",
          label: target.noteRequired ? "Note" : "Note (optional)",
          type: "textarea",
          required: target.noteRequired,
        },
      ]}
      extra={
        target.approvalRule ? (
          <p className="text-sm text-muted-foreground">
            This move waits for approval under {target.approvalRule}. The task
            stays where it is, and makes no other move, until the request is
            decided.
          </p>
        ) : undefined
      }
      onClose={onClose}
      onSubmit={async (values) => {
        await api.post(`/control-center/tasks/${taskId}/move`, {
          ...values,
          version,
          stateId: target.id,
        });
        await refresh();
      }}
    />
  );
}
