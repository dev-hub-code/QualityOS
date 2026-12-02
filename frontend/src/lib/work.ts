import type { StateCategory, TaskActivity, TaskPlace, TaskPriority, WorkflowState } from "@/lib/types";

export const PRIORITY_LABEL: Record<TaskPriority, string> = {
  LOW: "Low",
  MEDIUM: "Medium",
  HIGH: "High",
  URGENT: "Urgent",
};

export const PRIORITY_OPTIONS = (Object.keys(PRIORITY_LABEL) as TaskPriority[]).map((value) => ({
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
export function overdue(dueOn: string | null, category: StateCategory, today: string): boolean {
  return dueOn !== null && dueOn < today && (category === "OPEN" || category === "ACTIVE");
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
  if (typeof value === "string" && value in PRIORITY_LABEL) return PRIORITY_LABEL[value as TaskPriority];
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
        ...(after.note ? [`“${String(after.note)}”`] : []),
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
  if (states.length < 2 || states.length > 20) return "A workflow needs 2 to 20 states.";
  const codes = states.map(({ code }) => code);
  if (codes.some((code) => !/^[A-Z][A-Z0-9_]{0,49}$/.test(code)))
    return "State codes use capital letters, digits and underscores, starting with a letter.";
  if (new Set(codes).size !== codes.length) return "Each state needs its own code.";
  if (states.some(({ name }) => !name.trim())) return "Each state needs a name.";
  const initial = states.filter((state) => state.initial);
  if (initial.length !== 1) return "Choose exactly one state for tasks to start in.";
  if (initial[0].category === "DONE" || initial[0].category === "CANCELLED")
    return "Tasks cannot start in a state that finishes them.";
  if (!states.some(({ category }) => category === "DONE" || category === "CANCELLED"))
    return "At least one state must finish a task.";
  if (states.some((state) => state.next.some((code) => code === state.code || !codes.includes(code))))
    return "A move can only go to another state of this workflow.";
  return null;
}

/** Renaming a state's code in the editor keeps the moves that pointed at it. */
export function renameState(states: readonly WorkflowState[], index: number, code: string): WorkflowState[] {
  const was = states[index].code;
  return states.map((state, at) => ({
    ...state,
    code: at === index ? code : state.code,
    next: state.next.map((next) => (next === was ? code : next)),
  }));
}

/** Removing a state also removes every move into it. */
export function removeState(states: readonly WorkflowState[], index: number): WorkflowState[] {
  const gone = states[index].code;
  return states
    .filter((_, at) => at !== index)
    .map((state) => ({ ...state, next: state.next.filter((code) => code !== gone) }));
}

/** A task's place as one select value, "department|team", and back. */
export function placeValue(departmentId: string | null, teamId: string | null): string {
  return departmentId ? `${departmentId}|${teamId ?? ""}` : "";
}

export function fromPlaceValue(value: unknown): { departmentId: string | null; teamId: string | null } {
  const [department = "", team = ""] = typeof value === "string" ? value.split("|") : [];
  return { departmentId: department || null, teamId: team || null };
}

export function placeChoices(places: readonly TaskPlace[]) {
  return places.map((place) => ({
    value: placeValue(place.departmentId, place.teamId),
    label: place.teamName ? `${place.departmentName}: ${place.teamName}` : place.departmentName,
  }));
}
