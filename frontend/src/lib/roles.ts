import type { FieldDef } from "@/lib/record-form";
import type { ControlCenterPermission, ControlCenterRole } from "@/lib/types";

const PREFIX = "permission:";

/** One checkbox per permission, grouped by area, so a role is made by ticking what it allows. */
export function permissionFields(permissions: readonly ControlCenterPermission[]): FieldDef[] {
  return [...permissions]
    .sort((a, b) => a.area.localeCompare(b.area) || a.description.localeCompare(b.description))
    .map(({ code, area, description, privileged }) => ({
      name: `${PREFIX}${code}`,
      label: `${area}: ${description}${privileged ? " (makes the role privileged)" : ""}`,
      type: "checkbox",
    }));
}

/**
 * What the reader can tick when making or changing a role: only what they hold, and nothing that would make the role
 * privileged unless they are a Super Admin.
 */
export function offeredPermissions(
  permissions: readonly ControlCenterPermission[],
  held: readonly string[],
  superAdmin: boolean,
): ControlCenterPermission[] {
  return permissions.filter(({ code, privileged }) => held.includes(code) && (superAdmin || !privileged));
}

/** Whether the reader is a Super Admin: they hold the Super Admin role. */
export const readerIsSuper = (roles: readonly ControlCenterRole[]) => roles.some((role) => role.superAdmin && role.held);

/** The form's starting values for a role's permissions. */
export function permissionValues(held: readonly string[]): Record<string, boolean> {
  return Object.fromEntries(held.map((code) => [`${PREFIX}${code}`, true]));
}

/** Splits a submitted form into the role's own fields and the permissions ticked. */
export function chosenPermissions(values: Record<string, unknown>): {
  fields: Record<string, unknown>;
  permissions: string[];
} {
  const fields: Record<string, unknown> = {};
  const permissions: string[] = [];
  for (const [name, value] of Object.entries(values)) {
    if (!name.startsWith(PREFIX)) fields[name] = value;
    else if (value === true) permissions.push(name.slice(PREFIX.length));
  }
  return { fields, permissions: permissions.sort() };
}

/** A copy starts from the role's permissions under a name and code nobody has yet. */
export function copyOf(role: ControlCenterRole, roles: readonly ControlCenterRole[]): { code: string; name: string } {
  const codes = new Set(roles.map(({ code }) => code));
  const names = new Set(roles.map(({ name }) => name.toLowerCase()));
  for (let n = 1; ; n++) {
    const suffix = n === 1 ? "" : ` ${n}`;
    const name = `${role.name} (copy${suffix})`;
    const code = `${role.code}_COPY${n === 1 ? "" : `_${n}`}`.slice(0, 50);
    if (!codes.has(code) && !names.has(name.toLowerCase())) return { code, name };
  }
}

/**
 * Whether the reader may open the editor for a role. The database decides, but offering a change it will refuse only
 * wastes the reader's time: Super Admin is protected, a role one holds is not one's own to change, and nobody gives or
 * takes away what they do not hold. A privileged role is a Super Admin's to change.
 */
export function mayEdit(role: ControlCenterRole, held: readonly string[], superAdmin = false): boolean {
  return (
    !role.superAdmin &&
    !role.held &&
    (superAdmin || !role.privileged) &&
    role.permissions.every((code) => held.includes(code))
  );
}
