import type {
  MoveRule,
  StateCategory,
  TaskActivity,
  TaskNextState,
  TaskPlace,
  TaskPriority,
  Workflow,
  WorkflowState,
} from "@/lib/types";

export const PRIORITY_LABEL: Record<TaskPriority, string> = {
  LOW: "Low",
  MEDIUM: "Medium",
  HIGH: "High",
  URGENT: "Urgent",
};

export const PRIORITY_OPTIONS = (
  Object.keys(PRIORITY_LABEL) as TaskPriority[]
).map((value) => ({
  value,
  label: PRIORITY_LABEL[value],
}));

export const CATEGORY_LABEL: Record<StateCategory, string> = {
  OPEN: "Not started",
  ACTIVE: "In progress",
  DONE: "Done",
  CANCELLED: "Cancelled",
};

/** Whether a task is late: unfinished, with its due day before today. Days are compared as written, yyyy-mm-dd. */
export function overdue(
  dueOn: string | null,
  category: StateCategory,
  today: string,
): boolean {
  return (
    dueOn !== null &&
    dueOn < today &&
    (category === "OPEN" || category === "ACTIVE")
  );
}

const FIELD_LABEL: Record<string, string> = {
  title: "Title",
  description: "Description",
  priority: "Priority",
  department: "Department",
  team: "Team",
  dueOn: "Due",
};

const shown = (value: unknown) => {
  if (value === null || value === undefined || value === "") return "none";
  if (Array.isArray(value)) return value.length ? value.join(", ") : "nobody";
  if (typeof value === "string" && value in PRIORITY_LABEL)
    return PRIORITY_LABEL[value as TaskPriority];
  return String(value);
};

/** One line per thing that happened, in words. */
export function describeActivity(entry: TaskActivity): string[] {
  const before = entry.before ?? {};
  const after = entry.after ?? {};
  switch (entry.kind) {
    case "CREATED":
      return ["Started the task"];
    case "CHANGED":
      return Object.keys(after).map((key) =>
        key === "description"
          ? "Changed the description"
          : `${FIELD_LABEL[key] ?? key}: ${shown(before[key])} → ${shown(after[key])}`,
      );
    case "MOVED":
      return [
        `Moved from ${shown(before.state)} to ${shown(after.state)}`,
        ...(after.approval ? [`Approved under ${String(after.approval)}`] : []),
        ...(after.note ? [`“${String(after.note)}”`] : []),
      ];
    case "MOVE_REQUESTED":
      return [
        `Asked to move from ${shown(before.state)} to ${shown(after.state)}, waiting for approval ${shown(after.approval)}`,
        ...(after.note ? [`“${String(after.note)}”`] : []),
      ];
    case "MOVE_REFUSED":
      return [
        `The move to ${shown(after.state)} was refused (${shown(after.approval)})`,
      ];
    case "MOVE_WITHDRAWN":
      return [
        `The move to ${shown(after.state)} was withdrawn (${shown(after.approval)})`,
      ];
    case "MOVE_LAPSED":
      return [
        `The move to ${shown(after.state)} was approved (${shown(after.approval)}) but not made: the task had moved on or the move is no longer allowed`,
      ];
    case "ASSIGNED":
      return [`With: ${shown(before.assignees)} → ${shown(after.assignees)}`];
    case "COMMENTED":
      return ["Commented"];
    case "FILE_ADDED":
      return [`Added ${shown(after.file)}`];
    case "FILE_REMOVED":
      return [`Removed ${shown(before.file)}`];
  }
}

/** What is wrong with a workflow's states, in the database's own terms, before it is sent. Null when nothing is. */
export function statesProblem(states: readonly WorkflowState[]): string | null {
  if (states.length < 2 || states.length > 20)
    return "A workflow needs 2 to 20 states.";
  const codes = states.map(({ code }) => code);
  if (codes.some((code) => !/^[A-Z][A-Z0-9_]{0,49}$/.test(code)))
    return "State codes use capital letters, digits and underscores, starting with a letter.";
  if (new Set(codes).size !== codes.length)
    return "Each state needs its own code.";
  if (states.some(({ name }) => !name.trim()))
    return "Each state needs a name.";
  const initial = states.filter((state) => state.initial);
  if (initial.length !== 1)
    return "Choose exactly one state for tasks to start in.";
  if (initial[0].category === "DONE" || initial[0].category === "CANCELLED")
    return "Tasks cannot start in a state that finishes them.";
  if (
    !states.some(
      ({ category }) => category === "DONE" || category === "CANCELLED",
    )
  )
    return "At least one state must finish a task.";
  if (
    states.some((state) =>
      state.next.some((code) => code === state.code || !codes.includes(code)),
    )
  )
    return "A move can only go to another state of this workflow.";
  return null;
}

/** Renaming a state's code in the editor keeps the moves that pointed at it, and their rules. */
export function renameState(
  states: readonly WorkflowState[],
  index: number,
  code: string,
): WorkflowState[] {
  const was = states[index].code;
  return states.map((state, at) => ({
    ...state,
    code: at === index ? code : state.code,
    next: state.next.map((next) => (next === was ? code : next)),
    rules: state.rules?.map((rule) =>
      rule.to === was ? { ...rule, to: code } : rule,
    ),
  }));
}

/** Removing a state also removes every move into it, and their rules. */
export function removeState(
  states: readonly WorkflowState[],
  index: number,
): WorkflowState[] {
  const gone = states[index].code;
  return states
    .filter((_, at) => at !== index)
    .map((state) => ({
      ...state,
      next: state.next.filter((code) => code !== gone),
      rules: state.rules?.filter((rule) => rule.to !== gone),
    }));
}

const NO_RULE: Omit<MoveRule, "to"> = {
  permission: null,
  noteRequired: false,
  approvalRuleId: null,
};

/** What a move out of a state needs; nothing, when it has no rule. */
export function ruleFor(state: WorkflowState, to: string): MoveRule {
  return state.rules?.find((rule) => rule.to === to) ?? { ...NO_RULE, to };
}

/** The state with its rule for one move changed; a rule that needs nothing is dropped. */
export function withRule(state: WorkflowState, rule: MoveRule): WorkflowState {
  const others = (state.rules ?? []).filter(({ to }) => to !== rule.to);
  const needs = rule.permission || rule.noteRequired || rule.approvalRuleId;
  return { ...state, rules: needs ? [...others, rule] : others };
}

/** The states as a workflow is saved: only rules for moves the state still makes. */
export function statesToSend(states: readonly WorkflowState[]) {
  return states.map(
    ({ code, name, category, initial, next, notifyPermission, rules }) => ({
      code,
      name,
      category,
      initial,
      next,
      notifyPermission: notifyPermission || null,
      rules: (rules ?? [])
        .filter((rule) => next.includes(rule.to))
        .map(({ to, permission, noteRequired, approvalRuleId }) => ({
          to,
          permission,
          noteRequired,
          approvalRuleId,
        })),
    }),
  );
}

/** What a move needs, in words, for the move's button and the workflow's summary. */
export function moveNeeds(
  rule: Pick<MoveRule, "permission" | "noteRequired"> & {
    approvalRuleName?: string | null;
  },
) {
  return [
    ...(rule.permission ? [`needs ${rule.permission}`] : []),
    ...(rule.noteRequired ? ["needs a note"] : []),
    ...(rule.approvalRuleName
      ? [`waits for approval: ${rule.approvalRuleName}`]
      : []),
  ];
}

export function nextStateNeeds(state: TaskNextState): string[] {
  return moveNeeds({ ...state, approvalRuleName: state.approvalRule });
}

/** A board's columns: each state of the workflow in order, with the cards in it. */
export function boardColumns<T extends { stateId: string }>(
  workflow: Workflow,
  cards: readonly T[],
) {
  return workflow.states.map((state) => ({
    state,
    cards: cards.filter((card) => card.stateId === state.id),
  }));
}

/** Whether a card in one state may be dropped on another: the workflow allows the move. */
export function canDrop(
  workflow: Workflow,
  fromStateId: string,
  toStateId: string,
): boolean {
  const from = workflow.states.find((state) => state.id === fromStateId);
  const to = workflow.states.find((state) => state.id === toStateId);
  return Boolean(from && to && from.next.includes(to.code));
}

/** A task's place as one select value, "department|team", and back. */
export function placeValue(
  departmentId: string | null,
  teamId: string | null,
): string {
  return departmentId ? `${departmentId}|${teamId ?? ""}` : "";
}

export function fromPlaceValue(value: unknown): {
  departmentId: string | null;
  teamId: string | null;
} {
  const [department = "", team = ""] =
    typeof value === "string" ? value.split("|") : [];
  return { departmentId: department || null, teamId: team || null };
}

export function placeChoices(places: readonly TaskPlace[]) {
  return places.map((place) => ({
    value: placeValue(place.departmentId, place.teamId),
    label: place.teamName
      ? `${place.departmentName}: ${place.teamName}`
      : place.departmentName,
  }));
}
