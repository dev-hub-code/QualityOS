"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { applyServerErrors } from "@/components/forms/apply-server-errors";
import { Field, FormError } from "@/components/forms/field";
import { useFacilities } from "@/components/records/parts";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { ApiError, api, type PageResponse } from "@/lib/api";
import { inviteSchema, type InviteValues } from "@/lib/schemas";
import type { Invitation, Member, Role } from "@/lib/types";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { refreshAfterChange } from "@/lib/refresh";

function RolePicker({
  roles,
  selected,
  onChange,
}: {
  roles: Role[];
  selected: Set<string>;
  onChange: (next: Set<string>) => void;
}) {
  const { data: me } = useMe();
  // Only roles whose permissions you hold yourself can be given or taken away.
  const grantable = (role: Role) => role.permissions.every((permission) => me?.permissions.includes(permission));
  return (
    <fieldset className="max-h-56 space-y-2 overflow-y-auto">
      <legend className="mb-2 text-sm font-medium">Roles</legend>
      {roles.map((role) => (
        <div key={role.id} className="flex items-center gap-2">
          <Checkbox
            id={`role-${role.id}`}
            disabled={!grantable(role)}
            checked={selected.has(role.id)}
            onCheckedChange={(checked) => {
              const next = new Set(selected);
              if (checked) next.add(role.id);
              else next.delete(role.id);
              onChange(next);
            }}
          />
          <Label htmlFor={`role-${role.id}`} className="font-normal">
            {role.name}
          </Label>
        </div>
      ))}
    </fieldset>
  );
}

function AddMemberDialog({ roles, onClose }: { roles: Role[]; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [selected, setSelected] = useState(new Set<string>());
  const [formError, setFormError] = useState("");
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<InviteValues>({ resolver: zodResolver(inviteSchema) });

  async function onSubmit(values: InviteValues) {
    if (selected.size === 0) {
      setFormError("Choose at least one role.");
      return;
    }
    setFormError("");
    try {
      await api.post("/invitations", { email: values.email, roleIds: [...selected] });
      await refreshAfterChange(queryClient, { queryKey: ["invitations"] });
      onClose();
    } catch (error) {
      setFormError(applyServerErrors(error, setError));
    }
  }

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Invite user</DialogTitle>
        </DialogHeader>
        <form
      // A message from the last attempt goes, even when this one stops in the browser.
      onSubmit={(event) => {
        setFormError("");
        return handleSubmit(onSubmit)(event);
      }} className="space-y-4" noValidate>
          <FormError message={formError} />
          <Field label="Email" id="email" type="email" error={errors.email} {...register("email")} />
          <p className="text-sm text-muted-foreground">
            They will get a link by email, valid for seven days, and choose their own password.
          </p>
          <RolePicker roles={roles} selected={selected} onChange={setSelected} />
          <Button type="submit" disabled={isSubmitting}>
            Send invitation
          </Button>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function FacilitiesDialog({ member, onClose }: { member: Member; onClose: () => void }) {
  const queryClient = useQueryClient();
  const facilities = useFacilities();
  const [selected, setSelected] = useState(new Set(member.facilityIds));
  const [formError, setFormError] = useState("");
  async function save() {
    try {
      await api.put(`/users/${member.membershipId}/facilities`, { facilityIds: [...selected] });
      await refreshAfterChange(queryClient, { queryKey: ["users"] });
      onClose();
    } catch (error) {
      setFormError(error instanceof ApiError ? error.message : "Could not save.");
    }
  }
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Facilities for {member.fullName}</DialogTitle>
        </DialogHeader>
        <FormError message={formError} />
        <p className="text-sm text-muted-foreground">
          Choose none to allow every facility. This limits batches, traces, serial numbers and recalls.
        </p>
        <fieldset className="max-h-56 space-y-2 overflow-y-auto">
          <legend className="sr-only">Facilities</legend>
          {facilities.map((facility) => (
            <div key={facility.value} className="flex items-center gap-2">
              <Checkbox
                id={`facility-${facility.value}`}
                checked={selected.has(facility.value)}
                onCheckedChange={(checked) => {
                  const next = new Set(selected);
                  if (checked) next.add(facility.value);
                  else next.delete(facility.value);
                  setSelected(next);
                }}
              />
              <Label htmlFor={`facility-${facility.value}`} className="font-normal">
                {facility.label}
              </Label>
            </div>
          ))}
        </fieldset>
        <Button onClick={save}>Save</Button>
      </DialogContent>
    </Dialog>
  );
}

/** For a lost phone. The server decides who may be reset: only people who belong to this organisation alone. */
function ResetSecondFactorDialog({ member, onClose }: { member: Member; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [password, setPassword] = useState("");
  const reset = useMutation({
    mutationFn: () => api.post(`/users/${member.membershipId}/second-factor/reset`, { password }),
    onSuccess: async () => {
      await refreshAfterChange(queryClient, { queryKey: ["users"] });
      onClose();
    },
  });
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Reset two-factor authentication for {member.fullName}</DialogTitle>
        </DialogHeader>
        <form
          className="space-y-4"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            reset.mutate();
          }}
        >
          <FormError message={reset.error?.message} />
          <p className="text-sm text-muted-foreground">
            For a lost phone. Make sure it is really them asking. They are told by email, and sign in with their password
            alone until they set it up again.
          </p>
          <Field
            label="Your password"
            id="reset-password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(event) => setPassword(event.target.value)}
          />
          <Button type="submit" variant="destructive" disabled={reset.isPending || !password}>
            Reset
          </Button>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function EditRolesDialog({
  member,
  roles,
  onClose,
}: {
  member: Member;
  roles: Role[];
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [selected, setSelected] = useState(new Set(member.roles.map((role) => role.id)));
  const save = useMutation({
    mutationFn: () => api.put(`/users/${member.membershipId}/roles`, { roleIds: [...selected] }),
    onSuccess: async () => {
      await refreshAfterChange(queryClient, { queryKey: ["users"] });
      onClose();
    },
  });

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Roles for {member.fullName}</DialogTitle>
        </DialogHeader>
        <FormError message={save.error?.message} />
        <RolePicker roles={roles} selected={selected} onChange={setSelected} />
        <Button disabled={save.isPending || selected.size === 0} onClick={() => save.mutate()}>
          Save
        </Button>
      </DialogContent>
    </Dialog>
  );
}

function PendingInvitations() {
  const confirm = useConfirm();
  const queryClient = useQueryClient();
  const invitations = useQuery({
    queryKey: ["invitations"],
    queryFn: () => api.get<Invitation[]>("/invitations"),
  });
  const act = useMutation({
    mutationFn: ({ id, action }: { id: string; action: "resend" | "revoke" }) =>
      api.post(`/invitations/${id}/${action}`),
    onSuccess: () => refreshAfterChange(queryClient, { queryKey: ["invitations"] }),
  });
  if (!invitations.data?.length) return null;
  return (
    <section className="space-y-2">
      <h2 className="text-base font-semibold text-[#1b2a55]">Pending invitations</h2>
      <FormError message={act.error?.message} />
      <ul className="divide-y glass rounded-2xl text-sm">
        {invitations.data.map((invitation) => (
          <li key={invitation.id} className="flex flex-wrap items-center justify-between gap-2 p-3">
            <span>
              {invitation.email}
              {invitation.expired && <Badge variant="destructive" className="ml-2">Expired</Badge>}
            </span>
            <span>
              <Button variant="ghost" size="sm" onClick={() => act.mutate({ id: invitation.id, action: "resend" })}>
                Resend
              </Button>
              <Button variant="ghost" size="sm" onClick={() =>
                  confirm({
                    title: `Revoke the invitation to ${invitation.email}?`,
                    description: "The link stops working, and the user place is freed.",
                    confirmLabel: "Revoke invitation",
                    danger: true,
                  }).then((ok) => {
                    if (ok) void act.mutate({ id: invitation.id, action: "revoke" });
                  })
                }>
                Revoke
              </Button>
            </span>
          </li>
        ))}
      </ul>
    </section>
  );
}

export default function UsersPage() {
  const queryClient = useQueryClient();
  const confirm = useConfirm();
  const { data: me } = useMe();
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Member | null>(null);
  const [placing, setPlacing] = useState<Member | null>(null);
  const [resetting, setResetting] = useState<Member | null>(null);
  const users = useQuery({
    queryKey: ["users"],
    queryFn: () => api.get<PageResponse<Member>>("/users?size=100"),
  });
  const roles = useQuery({ queryKey: ["roles"], queryFn: () => api.get<Role[]>("/roles") });
  const facilities = useFacilities();
  const facilityLabel = (id: string) => facilities.find((facility) => facility.value === id)?.label ?? "Another plant";
  /** A member holding a role with permissions you lack, such as the Owner, is not yours to deactivate. */
  const outranks = (member: Member) =>
    member.roles.some((held) =>
      (roles.data?.find((role) => role.id === held.id)?.permissions ?? []).some(
        (permission) => !me?.permissions.includes(permission),
      ),
    );
  const setActive = useMutation({
    mutationFn: ({ member, active }: { member: Member; active: boolean }) =>
      api.post(`/users/${member.membershipId}/${active ? "activate" : "deactivate"}`),
    onSuccess: () => refreshAfterChange(queryClient, { queryKey: ["users"] }),
  });

  if (users.error instanceof ApiError && users.error.status === 403) {
    return <p>You do not have permission to manage users.</p>;
  }

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between gap-4">
        <h1 className="text-2xl font-bold tracking-tight text-[#1b2a55] sm:text-3xl">Users</h1>
        <Button onClick={() => setAdding(true)} disabled={!roles.data}>
          Invite user
        </Button>
      </div>
      <FormError message={setActive.error?.message} />
      <PendingInvitations />
      <div className="overflow-x-auto glass rounded-2xl">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              <TableHead>Email</TableHead>
              <TableHead>Roles</TableHead>
              <TableHead>Facilities</TableHead>
              <TableHead>Status</TableHead>
              <TableHead>Two-factor</TableHead>
              <TableHead>
                <span className="sr-only">Actions</span>
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {users.data?.items.map((member) => (
              <TableRow key={member.membershipId}>
                <TableCell>{member.fullName}</TableCell>
                <TableCell>{member.email}</TableCell>
                <TableCell>
                  <div className="flex flex-wrap gap-1">
                    {member.roles.map((role) => (
                      <Badge key={role.id} variant="secondary">
                        {role.name}
                      </Badge>
                    ))}
                  </div>
                </TableCell>
                <TableCell>
                  {member.facilityIds.length === 0
                    ? "All"
                    : member.facilityIds.map(facilityLabel).join(", ")}
                </TableCell>
                <TableCell>
                  <Badge variant={member.status === "ACTIVE" ? "outline" : "destructive"}>
                    {member.status === "ACTIVE" ? "Active" : "Inactive"}
                  </Badge>
                </TableCell>
                <TableCell>{member.secondFactor ? "On" : "Off"}</TableCell>
                <TableCell className="text-right min-w-36 whitespace-normal [&>*]:m-0.5">
                  <Button variant="ghost" size="sm" onClick={() => setEditing(member)}>
                    Edit roles
                  </Button>
                  <Button variant="ghost" size="sm" onClick={() => setPlacing(member)}>
                    Facilities
                  </Button>
                  {member.secondFactor && member.userId !== me?.user.id && !outranks(member) && (
                    <Button variant="ghost" size="sm" onClick={() => setResetting(member)}>
                      Reset two-factor
                    </Button>
                  )}
                  {member.userId !== me?.user.id && !outranks(member) && (
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() =>
                        member.status === "ACTIVE"
                          ? confirm({
                              title: `Deactivate ${member.fullName}?`,
                              description:
                                "They are signed out and can no longer sign in. Their records are kept, and you can activate them again.",
                              confirmLabel: "Deactivate",
                              danger: true,
                            }).then((ok) => {
                              if (ok) setActive.mutate({ member, active: false });
                            })
                          : setActive.mutate({ member, active: true })
                      }
                    >
                      {member.status === "ACTIVE" ? "Deactivate" : "Activate"}
                    </Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {adding && roles.data && <AddMemberDialog roles={roles.data} onClose={() => setAdding(false)} />}
      {resetting && <ResetSecondFactorDialog member={resetting} onClose={() => setResetting(null)} />}
      {placing && <FacilitiesDialog member={placing} onClose={() => setPlacing(null)} />}
      {editing && roles.data && (
        <EditRolesDialog member={editing} roles={roles.data} onClose={() => setEditing(null)} />
      )}
    </div>
  );
}
