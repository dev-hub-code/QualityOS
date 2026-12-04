"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { useApprovalRules } from "@/components/platform/approval-parts";
import { usePlaces, useWorkflows } from "@/components/platform/task-parts";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import {
  PageHeader,
  QueryState,
  Section,
  StatusBadge,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { api } from "@/lib/api";
import type {
  ApprovalRule,
  StateCategory,
  Workflow,
  WorkflowPermission,
  WorkflowState,
} from "@/lib/types";
import {
  CATEGORY_LABEL,
  moveNeeds,
  removeState,
  renameState,
  ruleFor,
  statesProblem,
  statesToSend,
  withRule,
} from "@/lib/work";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

const STARTER: WorkflowState[] = [
  {
    code: "TODO",
    name: "To do",
    category: "OPEN",
    initial: true,
    next: ["DONE"],
  },
  { code: "DONE", name: "Done", category: "DONE", initial: false, next: [] },
];

const usePermissions = () =>
  useQuery({
    queryKey: ["/control-center/workflows/permissions"],
    queryFn: () =>
      api.get<WorkflowPermission[]>("/control-center/workflows/permissions"),
  });

function PermissionSelect({
  label,
  value,
  permissions,
  onChange,
  none,
}: {
  label: string;
  value: string | null | undefined;
  permissions: WorkflowPermission[];
  onChange: (value: string | null) => void;
  none: string;
}) {
  return (
    <select
      aria-label={label}
      className={SELECT_CLASS}
      value={value ?? ""}
      onChange={(event) => onChange(event.target.value || null)}
    >
      <option value="">{none}</option>
      {permissions.map((permission) => (
        <option
          key={permission.code}
          value={permission.code}
          title={permission.description}
        >
          {permission.code}
        </option>
      ))}
    </select>
  );
}

/** What each move out of a state needs, and who is told when a task arrives in it. */
function StateRules({
  state,
  states,
  permissions,
  rules,
  onChange,
}: {
  state: WorkflowState;
  states: WorkflowState[];
  permissions: WorkflowPermission[];
  rules: ApprovalRule[];
  onChange: (state: WorkflowState) => void;
}) {
  const label = state.name || state.code;
  return (
    <div className="space-y-2 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-muted-foreground">
          When a task arrives, tell holders of
        </span>
        <PermissionSelect
          label={`${label}: tell holders of`}
          value={state.notifyPermission}
          permissions={permissions}
          none="Nobody more"
          onChange={(notifyPermission) =>
            onChange({ ...state, notifyPermission })
          }
        />
      </div>
      {state.next.map((code) => {
        const target = states.find((other) => other.code === code);
        const rule = ruleFor(state, code);
        const to = target?.name || code;
        return (
          <div
            key={code}
            className="flex flex-wrap items-center gap-2"
            role="group"
            aria-label={`Move ${label} to ${to}`}
          >
            <span className="w-32 text-muted-foreground">To {to}:</span>
            <PermissionSelect
              label={`Move ${label} to ${to}: permission`}
              value={rule.permission}
              permissions={permissions}
              none="Anyone working on it"
              onChange={(permission) =>
                onChange(withRule(state, { ...rule, permission }))
              }
            />
            <label className="flex items-center gap-1">
              <input
                type="checkbox"
                checked={rule.noteRequired}
                onChange={(event) =>
                  onChange(
                    withRule(state, {
                      ...rule,
                      noteRequired: event.target.checked,
                    }),
                  )
                }
              />
              Needs a note
            </label>
            <select
              aria-label={`Move ${label} to ${to}: approval`}
              className={SELECT_CLASS}
              value={rule.approvalRuleId ?? ""}
              onChange={(event) =>
                onChange(
                  withRule(state, {
                    ...rule,
                    approvalRuleId: event.target.value || null,
                  }),
                )
              }
            >
              <option value="">No approval</option>
              {rules.map((approval) => (
                <option key={approval.id} value={approval.id}>
                  Approval: {approval.name}
                  {approval.departmentName
                    ? ` (${approval.departmentName})`
                    : ""}
                </option>
              ))}
            </select>
          </div>
        );
      })}
    </div>
  );
}

/** The states of a workflow, and the moves out of each. */
function StatesEditor({
  states,
  onChange,
}: {
  states: WorkflowState[];
  onChange: (states: WorkflowState[]) => void;
}) {
  const { data: permissions = [] } = usePermissions();
  const { data: approvalRules = [] } = useApprovalRules();
  const rules = approvalRules.filter(
    (rule) => rule.active && rule.askedDirectly,
  );
  const set = (index: number, change: Partial<WorkflowState>) =>
    onChange(
      states.map((state, at) =>
        at === index
          ? { ...state, ...change }
          : change.initial
            ? { ...state, initial: false }
            : state,
      ),
    );
  return (
    <fieldset className="space-y-3">
      <legend className="text-sm font-medium">
        States, and where a task can move from each
      </legend>
      {states.map((state, index) => (
        <div
          key={index}
          className="space-y-2 rounded-xl border p-3"
          aria-label={`State ${index + 1}`}
          role="group"
        >
          <div className="flex flex-wrap gap-2">
            <Input
              aria-label={`State ${index + 1} code`}
              className="w-32"
              value={state.code}
              onChange={(event) =>
                onChange(
                  renameState(states, index, event.target.value.toUpperCase()),
                )
              }
            />
            <Input
              aria-label={`State ${index + 1} name`}
              className="w-40"
              value={state.name}
              onChange={(event) => set(index, { name: event.target.value })}
            />
            <select
              aria-label={`State ${index + 1} kind`}
              className={SELECT_CLASS}
              value={state.category}
              onChange={(event) =>
                set(index, { category: event.target.value as StateCategory })
              }
            >
              {(Object.keys(CATEGORY_LABEL) as StateCategory[]).map(
                (category) => (
                  <option key={category} value={category}>
                    {CATEGORY_LABEL[category]}
                  </option>
                ),
              )}
            </select>
            <label className="flex items-center gap-1 text-sm">
              <input
                type="radio"
                name="initial"
                checked={state.initial}
                onChange={() => set(index, { initial: true })}
              />
              Starts here
            </label>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              disabled={(state.tasks ?? 0) > 0}
              title={
                (state.tasks ?? 0) > 0 ? "Tasks are in this state" : undefined
              }
              onClick={() => onChange(removeState(states, index))}
            >
              Remove
            </Button>
          </div>
          <div className="flex flex-wrap gap-3 text-sm">
            <span className="text-muted-foreground">Moves to:</span>
            {states
              .filter((other) => other.code !== state.code)
              .map((other) => (
                <label key={other.code} className="flex items-center gap-1">
                  <input
                    type="checkbox"
                    checked={state.next.includes(other.code)}
                    onChange={(event) =>
                      set(index, {
                        next: event.target.checked
                          ? [...state.next, other.code]
                          : state.next.filter((code) => code !== other.code),
                      })
                    }
                  />
                  {other.name || other.code}
                </label>
              ))}
          </div>
          <StateRules
            state={state}
            states={states}
            permissions={permissions}
            rules={rules}
            onChange={(changed) =>
              onChange(
                states.map((each, at) => (at === index ? changed : each)),
              )
            }
          />
        </div>
      ))}
      <Button
        type="button"
        variant="outline"
        size="sm"
        disabled={states.length >= 20}
        onClick={() =>
          onChange([
            ...states,
            {
              code: "",
              name: "",
              category: "ACTIVE",
              initial: false,
              next: [],
            },
          ])
        }
      >
        Add a state
      </Button>
    </fieldset>
  );
}

function WorkflowDialog({
  workflow,
  onClose,
}: {
  workflow?: Workflow;
  onClose: () => void;
}) {
  const refresh = useRefresh();
  const { data: places } = usePlaces();
  const [states, setStates] = useState<WorkflowState[]>(
    workflow?.states ?? STARTER,
  );
  if (!places) return null;
  const departments = places
    .filter(({ teamId }) => !teamId)
    .map(({ departmentId, departmentName }) => ({
      value: departmentId,
      label: departmentName,
    }));
  return (
    <RecordDialog
      title={workflow ? `Change ${workflow.name}` : "New workflow"}
      fields={[
        ...(workflow ? [] : [{ name: "code", label: "Code", required: true }]),
        { name: "name", label: "Name", required: true },
        { name: "description", label: "Description", type: "textarea" },
        {
          name: "departmentId",
          label: "Only for the department",
          type: "select",
          options: departments,
        },
        ...(workflow
          ? [
              {
                name: "active",
                label: "Offered for new tasks",
                type: "checkbox" as const,
              },
            ]
          : []),
        REASON_FIELD,
      ]}
      record={workflow ?? {}}
      extra={<StatesEditor states={states} onChange={setStates} />}
      onClose={onClose}
      onSubmit={async (values) => {
        const problem = statesProblem(states);
        if (problem) throw new Error(problem);
        const sent = statesToSend(states);
        if (workflow) {
          await api.put(`/control-center/workflows/${workflow.id}`, {
            ...values,
            active: Boolean(values.active),
            version: workflow.version,
            states: sent,
          });
        } else {
          await api.post("/control-center/workflows", {
            ...values,
            states: sent,
          });
        }
        await refresh();
      }}
    />
  );
}

export default function WorkflowsPage() {
  const { data, error } = useWorkflows();
  const [editing, setEditing] = useState<Workflow | "new" | null>(null);
  return (
    <div className="space-y-6">
      <PageHeader
        title="Workflows"
        subtitle="The states a task moves through, the moves allowed between them, and what each move needs."
      >
        <Button onClick={() => setEditing("new")}>New workflow</Button>
      </PageHeader>
      {!data ? (
        <QueryState error={error} />
      ) : (
        data.map((workflow) => (
          <Section
            key={workflow.id}
            title={workflow.name}
            action={
              <Button
                variant="outline"
                size="sm"
                onClick={() => setEditing(workflow)}
              >
                Change {workflow.name}
              </Button>
            }
          >
            <p className="mb-3 text-sm text-muted-foreground">
              {workflow.isDefault && "The default. "}
              {workflow.departmentName
                ? `Only for ${workflow.departmentName}. `
                : "For every department. "}
              {workflow.active ? "" : "Not offered for new tasks. "}
              {workflow.tasks} {workflow.tasks === 1 ? "task" : "tasks"}.
            </p>
            <ol className="space-y-1 text-sm">
              {workflow.states.map((state) => (
                <li
                  key={state.code}
                  className="flex flex-wrap items-center gap-2"
                >
                  <StatusBadge status={state.category} label={state.name} />
                  {state.initial && (
                    <span className="text-muted-foreground">(starts here)</span>
                  )}
                  <span className="text-muted-foreground">
                    →{" "}
                    {state.next
                      .map((code) => {
                        const name =
                          workflow.states.find((other) => other.code === code)
                            ?.name ?? code;
                        const needs = moveNeeds(ruleFor(state, code));
                        return needs.length
                          ? `${name} (${needs.join(", ")})`
                          : name;
                      })
                      .join(", ") || "nowhere"}
                    {state.notifyPermission &&
                      `; on arrival, ${state.notifyPermission} holders are told`}
                  </span>
                </li>
              ))}
            </ol>
          </Section>
        ))
      )}
      {editing && (
        <WorkflowDialog
          workflow={editing === "new" ? undefined : editing}
          onClose={() => setEditing(null)}
        />
      )}
    </div>
  );
}
