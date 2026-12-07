"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import {
  PageHeader,
  QueryState,
  RecordLink,
  Section,
  StatusBadge,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import { holdsLimitable, SCOPE_LABEL, SCOPE_OPTIONS } from "@/lib/organisation";
import {
  operatorListPath,
  pageSummary,
  OPERATOR_PAGE_SIZE,
} from "@/lib/operators-list";
import type {
  ControlCenterPermission,
  ControlCenterRole,
  OperatorInvitation,
  OperatorList,
  PlatformOperator,
} from "@/lib/types";

type Adding = "account" | "invitation";
type Change = {
  operator: PlatformOperator;
  active: boolean;
  role?: boolean;
  authenticator?: boolean;
};

const AUTHENTICATOR: Record<PlatformOperator["secondFactor"], string> = {
  NONE: "Not set up",
  PENDING: "Being set up",
  ENROLLED: "Set up",
};

function chosenRoles(chosen: Record<string, unknown>) {
  const roles = Object.keys(chosen).filter((name) => chosen[name] === true);
  const scopes = Object.fromEntries(
    roles
      .filter((role) => chosen[`scope:${role}`])
      .map((role) => [role, chosen[`scope:${role}`]]),
  );
  return { roles, scopes };
}

export default function PlatformOperatorsPage() {
  const refresh = useRefresh();
  const { data: me } = useMe();
  const manage = me?.permissions.includes("PLATFORM_OPERATOR_MANAGE") ?? false;
  const reset =
    me?.permissions.includes("PLATFORM_SECOND_FACTOR_RESET") ?? false;
  const [adding, setAdding] = useState<Adding | null>(null);
  const [resending, setResending] = useState<OperatorInvitation | null>(null);
  const [revoking, setRevoking] = useState<OperatorInvitation | null>(null);
  const [resettingAccount, setResettingAccount] = useState(false);
  const [change, setChange] = useState<Change | null>(null);
  const [search, setSearch] = useState("");
  const [state, setState] = useState("");
  const [page, setPage] = useState(0);
  const path = operatorListPath(search, state, page);
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<OperatorList>(path),
    placeholderData: keepPreviousData,
  });
  const superAdmin = data?.viewerSuperAdmin ?? false;
  const { data: invitations } = useQuery({
    queryKey: ["/platform/invitations"],
    queryFn: () => api.get<OperatorInvitation[]>("/platform/invitations"),
  });
  const { data: roles } = useQuery({
    queryKey: ["/control-center/roles"],
    queryFn: () => api.get<ControlCenterRole[]>("/control-center/roles"),
    enabled: manage,
  });
  const { data: permissions } = useQuery({
    queryKey: ["/control-center/permissions"],
    queryFn: () =>
      api.get<ControlCenterPermission[]>("/control-center/permissions"),
    enabled: manage,
  });
  const choices = (roles ?? []).filter(
    ({ active, assignable }) => active && assignable,
  );
  const addFields: FieldDef[] = [
    {
      name: "email",
      label:
        adding === "invitation"
          ? "Email"
          : "Email of an existing, confirmed account",
      required: true,
    },
    {
      name: "role",
      label: "Role",
      type: "select",
      required: true,
      options: choices.map(({ code, name }) => ({ value: code, label: name })),
    },
    {
      name: "scope",
      label: "Reaches",
      type: "select",
      required: true,
      options: SCOPE_OPTIONS,
    },
    REASON_FIELD,
  ];
  /** What someone holds is always listed, so that saving cannot drop a role the reader was not shown. */
  const roleFields = (operator: PlatformOperator): FieldDef[] =>
    (roles ?? [])
      .filter(
        ({ code, active, assignable }) =>
          (active && assignable) || operator.roles.includes(code),
      )
      .flatMap((role): FieldDef[] => [
        { name: role.code, label: role.name, type: "checkbox" },
        ...(holdsLimitable(role, permissions ?? [])
          ? [
              {
                name: `scope:${role.code}`,
                label: `${role.name} reaches`,
                type: "select" as const,
                options: SCOPE_OPTIONS,
              },
            ]
          : []),
      ]);
  const scopesOf = (operator: PlatformOperator) =>
    Object.fromEntries(
      operator.roles.map((code, index) => [code, operator.scopes[index]]),
    );
  return (
    <div className="space-y-6">
      <PageHeader
        title="Operators"
        subtitle="Who can use the Control Center. Being an organisation's administrator gives no access here."
      >
        {reset && (
          <Button variant="outline" onClick={() => setResettingAccount(true)}>
            Reset a customer&apos;s authenticator
          </Button>
        )}
        {manage && (
          <Button
            variant="outline"
            disabled={!roles}
            onClick={() => setAdding("account")}
          >
            Add operator
          </Button>
        )}
        {manage && (
          <Button disabled={!roles} onClick={() => setAdding("invitation")}>
            Invite
          </Button>
        )}
      </PageHeader>
      <div className="flex flex-wrap items-end gap-3">
        <div className="space-y-1.5">
          <Label htmlFor="operator-search">Name or email</Label>
          <Input
            id="operator-search"
            type="search"
            value={search}
            onChange={(event) => {
              setSearch(event.target.value);
              setPage(0);
            }}
          />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="operator-state">State</Label>
          <select
            id="operator-state"
            className="h-9 rounded-xl border border-input bg-white/70 px-2 text-sm"
            value={state}
            onChange={(event) => {
              setState(event.target.value);
              setPage(0);
            }}
          >
            <option value="">All</option>
            <option value="ACTIVE">Active</option>
            <option value="INACTIVE">Deactivated</option>
          </select>
        </div>
      </div>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <>
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Operator</TableHead>
                  <TableHead>Roles</TableHead>
                  <TableHead>State</TableHead>
                  <TableHead>Authenticator</TableHead>
                  <TableHead>Added</TableHead>
                  <TableHead>Last action</TableHead>
                  <TableHead className="text-right">Actions</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={7} className="text-muted-foreground">
                      No operator matches.
                    </TableCell>
                  </TableRow>
                )}
                {data.items.map((operator) => (
                  <TableRow key={operator.userId}>
                    <TableCell>
                      <div className="font-medium">{operator.fullName}</div>
                      <div className="text-sm [overflow-wrap:anywhere] text-muted-foreground">
                        {operator.email}
                      </div>
                    </TableCell>
                    <TableCell>
                      {operator.roleNames
                        .map((name, index) =>
                          operator.scopes[index] === "ORGANISATION"
                            ? name
                            : `${name} (${SCOPE_LABEL[operator.scopes[index]].toLowerCase()})`,
                        )
                        .join(", ") || "None"}
                    </TableCell>
                    <TableCell>
                      <StatusBadge
                        status={
                          operator.deactivatedAt ? "DEACTIVATED" : "ACTIVE"
                        }
                      />
                    </TableCell>
                    <TableCell className="whitespace-nowrap">
                      {AUTHENTICATOR[operator.secondFactor]}
                    </TableCell>
                    <TableCell>
                      <div className="whitespace-nowrap">
                        {formatDate(operator.addedAt)}
                      </div>
                      {operator.addedBy && (
                        <div className="text-sm [overflow-wrap:anywhere] text-muted-foreground">
                          by {operator.addedBy}
                        </div>
                      )}
                    </TableCell>
                    <TableCell className="whitespace-nowrap">
                      {operator.lastActivity
                        ? formatDate(operator.lastActivity)
                        : "None"}
                    </TableCell>
                    <TableCell className="text-right min-w-36 whitespace-normal [&>*]:m-0.5">
                      <RecordLink
                        href={`/platform/audit-logs?q=${encodeURIComponent(operator.email)}`}
                      >
                        Activity
                      </RecordLink>
                      {manage && (
                        <>
                          {operator.userId !== me?.user.id && (
                            <Button
                              size="sm"
                              variant="outline"
                              disabled={!roles || !permissions}
                              onClick={() =>
                                setChange({
                                  operator,
                                  active: true,
                                  role: true,
                                })
                              }
                            >
                              Change roles
                            </Button>
                          )}
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() =>
                              setChange({
                                operator,
                                active: !!operator.deactivatedAt,
                              })
                            }
                          >
                            {operator.deactivatedAt
                              ? "Reactivate"
                              : "Deactivate"}
                          </Button>
                        </>
                      )}
                      {reset &&
                        operator.secondFactor !== "NONE" &&
                        (superAdmin ||
                          (!operator.superAdmin &&
                            operator.userId !== me?.user.id)) && (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() =>
                              setChange({
                                operator,
                                active: true,
                                authenticator: true,
                              })
                            }
                          >
                            Reset authenticator
                          </Button>
                        )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-sm text-muted-foreground" aria-live="polite">
              {pageSummary(page, data.items.length, data.total)}
            </span>
            <Button
              variant="outline"
              disabled={page === 0}
              onClick={() => setPage(page - 1)}
            >
              Previous
            </Button>
            <Button
              variant="outline"
              disabled={(page + 1) * OPERATOR_PAGE_SIZE >= data.total}
              onClick={() => setPage(page + 1)}
            >
              Next
            </Button>
          </div>
        </>
      )}
      {!!invitations?.length && (
        <Section title="Open invitations">
          <Table>
            <TableBody>
              {invitations.map((invitation) => (
                <TableRow key={invitation.id}>
                  <TableCell className="[overflow-wrap:anywhere]">
                    {invitation.email}
                  </TableCell>
                  <TableCell>{invitation.roleName}</TableCell>
                  <TableCell>
                    <StatusBadge
                      status={
                        new Date(invitation.expiresAt) < new Date()
                          ? "EXPIRED"
                          : "INVITED"
                      }
                    />
                  </TableCell>
                  <TableCell className="whitespace-nowrap">
                    Until {formatDate(invitation.expiresAt)}
                  </TableCell>
                  {manage && (
                    <TableCell className="min-w-36 text-right whitespace-normal [&>*]:m-0.5">
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setResending(invitation)}
                      >
                        Send again
                      </Button>
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setRevoking(invitation)}
                      >
                        Withdraw
                      </Button>
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Section>
      )}
      {resettingAccount && (
        <RecordDialog
          title="Reset a customer's authenticator"
          fields={[
            { name: "email", label: "Email", required: true },
            REASON_FIELD,
          ]}
          extra={
            <p className="text-sm text-muted-foreground">
              For someone their own organisation cannot help, such as its only
              owner. Make sure it is really them asking. They are told by email,
              and sign in with their password alone until they set it up again.
            </p>
          }
          onClose={() => setResettingAccount(false)}
          onSubmit={async (values) => {
            await api.post("/platform/accounts/second-factor/reset", values);
            await refresh();
          }}
        />
      )}
      {adding && (
        <RecordDialog
          title={adding === "invitation" ? "Invite" : "Add operator"}
          fields={addFields}
          record={{ scope: "ORGANISATION" }}
          extra={
            adding === "invitation" ? (
              <p className="text-sm text-muted-foreground">
                They get an email with a link that works for seven days, and
                choose their own password.
              </p>
            ) : undefined
          }
          onClose={() => setAdding(null)}
          onSubmit={async (values) => {
            await api.post(
              adding === "invitation"
                ? "/platform/invitations"
                : "/platform/operators",
              values,
            );
            await refresh();
          }}
        />
      )}
      {resending && (
        <RecordDialog
          title={`Send the invitation to ${resending.email} again`}
          fields={[]}
          extra={
            <p className="text-sm text-muted-foreground">
              The link sent before stops working.
            </p>
          }
          onClose={() => setResending(null)}
          onSubmit={async () => {
            await api.post(`/platform/invitations/${resending.id}/resend`, {});
            await refresh();
          }}
        />
      )}
      {revoking && (
        <RecordDialog
          title={`Withdraw the invitation to ${revoking.email}`}
          fields={[]}
          extra={
            <p className="text-sm text-muted-foreground">
              Its link stops working.
            </p>
          }
          onClose={() => setRevoking(null)}
          onSubmit={async () => {
            await api.post(`/platform/invitations/${revoking.id}/revoke`, {});
            await refresh();
          }}
        />
      )}
      {change && (
        <RecordDialog
          title={
            change.authenticator
              ? `Reset the authenticator of ${change.operator.email}`
              : change.role
                ? `Change roles of ${change.operator.email}`
                : `${change.active ? "Reactivate" : "Deactivate"} ${change.operator.email}`
          }
          fields={
            change.role
              ? [...roleFields(change.operator), REASON_FIELD]
              : [REASON_FIELD]
          }
          record={{
            ...Object.fromEntries(
              (roles ?? []).map(({ code }) => [
                `scope:${code}`,
                scopesOf(change.operator)[code] ?? "ORGANISATION",
              ]),
            ),
            ...Object.fromEntries(
              change.operator.roles.map((role) => [role, true]),
            ),
          }}
          extra={
            change.authenticator ? (
              <p className="text-sm text-muted-foreground">
                For a lost phone. They are told by email, and sign in with their
                password alone until they set up a new authenticator app.
              </p>
            ) : undefined
          }
          onClose={() => setChange(null)}
          onSubmit={async ({ reason, ...chosen }) => {
            if (change.authenticator) {
              await api.post(
                `/platform/operators/${change.operator.userId}/second-factor/reset`,
                { reason },
              );
              await refresh();
              return;
            }
            await api.put(`/platform/operators/${change.operator.userId}`, {
              reason,
              ...(change.role ? chosenRoles(chosen) : {}),
              active: change.role
                ? !change.operator.deactivatedAt
                : change.active,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
