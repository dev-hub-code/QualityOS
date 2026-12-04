"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { PageHeader, QueryState, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import { CeilingReview } from "@/components/platform/ceiling-review";
import { PrivilegedRoles } from "@/components/platform/privileged-roles";
import { chosenPermissions, copyOf, mayEdit, offeredPermissions, permissionFields, permissionValues, readerIsSuper } from "@/lib/roles";
import type { ControlCenterPermission, ControlCenterRole } from "@/lib/types";

type Editing = { kind: "new" } | { kind: "copy"; role: ControlCenterRole } | { kind: "change"; role: ControlCenterRole };

const ROLES = "/control-center/roles";

export default function RolesPage() {
  const refresh = useRefresh();
  const { data: me } = useMe();
  const held = me?.permissions ?? [];
  const manage = held.includes("CC_ROLE_MANAGE");
  const [editing, setEditing] = useState<Editing | null>(null);
  const [marking, setMarking] = useState<ControlCenterRole | null>(null);
  const { data: roles, error } = useQuery({ queryKey: [ROLES], queryFn: () => api.get<ControlCenterRole[]>(ROLES) });
  const { data: permissions } = useQuery({
    queryKey: ["/control-center/permissions"],
    queryFn: () => api.get<ControlCenterPermission[]>("/control-center/permissions"),
  });
  const described = new Map((permissions ?? []).map((permission) => [permission.code, permission]));
  const superAdmin = readerIsSuper(roles ?? []);
  /** Only what the reader holds can be ticked, and only a Super Admin makes a role privileged: the database refuses more. */
  const offered = offeredPermissions(permissions ?? [], held, superAdmin);

  const fields = (editing: Editing): FieldDef[] => [
    ...(editing.kind === "change"
      ? []
      : [{ name: "code", label: "Code (capital letters, digits and underscores)", required: true }]),
    { name: "name", label: "Name", required: true },
    { name: "description", label: "Description", type: "textarea" },
    ...(editing.kind === "change" ? [{ name: "active", label: "Active", type: "checkbox" as const }] : []),
    ...permissionFields(offered),
    REASON_FIELD,
  ];
  const record = (editing: Editing) => {
    if (editing.kind === "new") return {};
    const { role } = editing;
    const base = editing.kind === "copy" ? { ...copyOf(role, roles ?? []), description: role.description } : role;
    return { ...base, ...permissionValues(role.permissions) };
  };

  return (
    <div className="space-y-6">
      <PageHeader
        title="Roles"
        subtitle="What each role allows. A change applies to everyone who holds the role from their next request, with no release."
      >
        {manage && (
          <Button disabled={!permissions} onClick={() => setEditing({ kind: "new" })}>
            New role
          </Button>
        )}
      </PageHeader>
      {!roles ? (
        <QueryState error={error} />
      ) : (
        <div className="overflow-x-auto">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Role</TableHead>
                <TableHead>Allows</TableHead>
                <TableHead>Held by</TableHead>
                <TableHead>State</TableHead>
                {manage && <TableHead className="text-right">Actions</TableHead>}
              </TableRow>
            </TableHeader>
            <TableBody>
              {roles.map((role) => (
                <TableRow key={role.id}>
                  <TableCell className="align-top">
                    <div className="font-medium">{role.name}</div>
                    <div className="text-xs text-muted-foreground">{role.code}</div>
                    {role.privileged && !role.superAdmin && (
                      <div className="mt-1 inline-block rounded-full bg-amber-100 px-2 py-0.5 text-xs font-medium text-amber-900">
                        Privileged: only a Super Admin gives it
                      </div>
                    )}
                    {role.description && <div className="text-sm text-muted-foreground">{role.description}</div>}
                  </TableCell>
                  <TableCell className="align-top text-sm">
                    {role.superAdmin ? (
                      "Everything, including permissions added later. It cannot be changed."
                    ) : role.permissions.length === 0 ? (
                      "Nothing yet"
                    ) : (
                      <ul className="space-y-0.5">
                        {role.permissions.map((code) => (
                          <li key={code} title={code}>
                            {described.get(code)?.description ?? code}
                          </li>
                        ))}
                      </ul>
                    )}
                  </TableCell>
                  <TableCell className="align-top tabular-nums">{role.holders}</TableCell>
                  <TableCell className="align-top">
                    <StatusBadge status={role.active ? "ACTIVE" : "INACTIVE"} />
                  </TableCell>
                  {manage && (
                    <TableCell className="min-w-36 text-right align-top whitespace-normal [&>*]:m-0.5">
                      {mayEdit(role, held, superAdmin) && (
                        <Button size="sm" variant="outline" disabled={!permissions} onClick={() => setEditing({ kind: "change", role })}>
                          Edit
                        </Button>
                      )}
                      {!role.superAdmin && (superAdmin || !role.privileged) && role.permissions.every((code) => held.includes(code)) && (
                        <Button size="sm" variant="outline" disabled={!permissions} onClick={() => setEditing({ kind: "copy", role })}>
                          Copy
                        </Button>
                      )}
                      {superAdmin && !role.superAdmin && (
                        <Button size="sm" variant="ghost" onClick={() => setMarking(role)}>
                          {role.markedPrivileged ? "Unmark privileged" : "Mark privileged"}
                        </Button>
                      )}
                      {role.held && <div className="text-xs text-muted-foreground">You hold this role</div>}
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {superAdmin && <CeilingReview />}
      {superAdmin && <PrivilegedRoles />}
      {marking && (
        <RecordDialog
          title={marking.markedPrivileged ? `Unmark ${marking.name} privileged` : `Mark ${marking.name} privileged`}
          fields={[REASON_FIELD]}
          extra={
            <p className="text-sm text-muted-foreground">
              {marking.markedPrivileged
                ? "It stays privileged if it holds a permission that makes it so."
                : "Only a Super Admin will give it, take it away or change it. Anyone who holds it keeps it; those given it by someone else are listed below for you to keep or remove."}
            </p>
          }
          onClose={() => setMarking(null)}
          onSubmit={async (values) => {
            await api.put(`${ROLES}/${marking.id}/privileged`, {
              version: marking.version,
              privileged: !marking.markedPrivileged,
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
      {editing && (
        <RecordDialog
          title={
            editing.kind === "new" ? "New role" : editing.kind === "copy" ? `Copy ${editing.role.name}` : `Edit ${editing.role.name}`
          }
          fields={fields(editing)}
          record={record(editing)}
          extra={
            <p className="text-sm text-muted-foreground">
              You can only give a role what you hold yourself. Anyone who holds it gets the change on their next request.
            </p>
          }
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            const { fields, permissions } = chosenPermissions(values);
            if (editing.kind === "change") {
              await api.put(`${ROLES}/${editing.role.id}`, {
                ...fields,
                active: fields.active === true,
                version: editing.role.version,
                permissions,
              });
            } else {
              await api.post(ROLES, { ...fields, permissions });
            }
            await refresh();
          }}
        />
      )}
    </div>
  );
}
