import type { FieldOption } from "@/lib/record-form";
import type {
  ControlCenterPermission,
  ControlCenterRole,
  Department,
  EmployeeHistoryEntry,
  EmploymentStatus,
  HierarchyEntry,
  RoleScope,
  Team,
} from "@/lib/types";

export const SCOPE_LABEL: Record<RoleScope, string> = {
  ORGANISATION: "Whole organisation",
  DEPARTMENT: "Own department",
  TEAM: "Own team",
};

export const SCOPE_OPTIONS: FieldOption[] = Object.entries(SCOPE_LABEL).map(([value, label]) => ({ value, label }));

export const STATUS_LABEL: Record<EmploymentStatus, string> = {
  PROBATION: "Probation",
  ACTIVE: "Active",
  ON_LEAVE: "On leave",
  NOTICE_PERIOD: "Notice period",
  EXITED: "Left",
};

export const STATUS_OPTIONS: FieldOption[] = Object.entries(STATUS_LABEL).map(([value, label]) => ({ value, label }));

const KIND_LABEL: Record<string, string> = {
  JOINED: "Joined",
  TRANSFERRED: "Transferred",
  MANAGER_CHANGED: "Manager changed",
  STATUS_CHANGED: "Status changed",
  DESIGNATION_CHANGED: "Designation changed",
  DETAILS_CHANGED: "Details changed",
  EXITED: "Left",
  REJOINED: "Rejoined",
};

export const kindLabel = (kind: string) => KIND_LABEL[kind] ?? kind;

/** A role nothing of which can be limited is only ever given over the whole organisation. */
export function holdsLimitable(role: ControlCenterRole, permissions: ControlCenterPermission[]): boolean {
  return !role.superAdmin && permissions.some(({ code, scopable }) => scopable && role.permissions.includes(code));
}

/** Today in India, where employment dates are counted. */
export const today = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Kolkata" }).format(new Date());

/** A department and perhaps one of its teams, as one choice, so that no team can be chosen outside its department. */
export const placeValue = (departmentId: string | null, teamId: string | null) =>
  departmentId ? `${departmentId}|${teamId ?? ""}` : "";

export function fromPlace(value: unknown): { departmentId: string | null; teamId: string | null } {
  const [departmentId, teamId] = typeof value === "string" ? value.split("|") : [];
  return { departmentId: departmentId || null, teamId: teamId || null };
}

/** @param held always offered, so that saving does not drop a place that has since closed */
export function placeOptions(departments: Department[], teams: Team[], held = ""): FieldOption[] {
  const open = (active: boolean, value: string) => active || value === held;
  return departments.flatMap((department) => [
    ...(open(department.active, placeValue(department.id, null))
      ? [{ value: placeValue(department.id, null), label: department.name }]
      : []),
    ...teams
      .filter((team) => team.departmentId === department.id)
      .filter((team) => open(team.active && department.active, placeValue(department.id, team.id)))
      .map((team) => ({ value: placeValue(department.id, team.id), label: `${department.name}: ${team.name}` })),
  ]);
}

/** What one change altered, in words, against the one before it. */
export function historyChanges(entry: EmployeeHistoryEntry, before?: EmployeeHistoryEntry): string[] {
  const facts = (of?: EmployeeHistoryEntry): [string, string | null][] => [
    ["Name", of?.fullName ?? null],
    ["Email", of?.email ?? null],
    ["Designation", of?.designation ?? null],
    ["Department", of?.departmentName ?? null],
    ["Team", of?.teamName ?? null],
    ["Manager", of?.managerName ?? null],
    ["Status", of ? STATUS_LABEL[of.status] : null],
  ];
  const earlier = facts(before);
  return facts(entry).flatMap(([label, value], index) => {
    const old = earlier[index][1];
    if (value === old) return [];
    if (!before) return [`${label}: ${value}`];
    return [`${label}: ${old ?? "none"} → ${value ?? "none"}`];
  });
}

export interface HierarchyNode extends HierarchyEntry {
  reports: HierarchyNode[];
}

/** Someone whose manager the reader cannot see heads a tree of their own. */
export function hierarchyTree(entries: HierarchyEntry[]): HierarchyNode[] {
  const nodes = new Map(entries.map((entry) => [entry.id, { ...entry, reports: [] as HierarchyNode[] }]));
  const roots: HierarchyNode[] = [];
  for (const node of nodes.values()) {
    const manager = node.managerId ? nodes.get(node.managerId) : undefined;
    (manager ? manager.reports : roots).push(node);
  }
  return roots;
}
