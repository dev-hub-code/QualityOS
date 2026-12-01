"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { formatDate } from "@/components/billing/subscription-banner";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { PageHeader, QueryState, RecordLink, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import type { PlatformOperator } from "@/lib/types";

/** The platform's teams. The server decides what each may open; these lines only describe it. */
const ROLES = [
  { value: "SUPER_ADMIN", label: "Super Admin: everything, including every team's users" },
  { value: "SUPPORT_ADMIN", label: "Support: customers, tickets and usage; suspend, extend, retry email" },
  { value: "SALES", label: "Sales: reads customers, plans and usage" },
  { value: "BILLING_ADMIN", label: "Finance: customers, plans, invoices, payments" },
  { value: "READ_ONLY_AUDITOR", label: "Audit: reads everything, changes nothing" },
  { value: "SECURITY_ADMIN", label: "Security: operators and audit log; resets authenticators" },
  { value: "DATA_ANALYST", label: "Data analytics: reads dashboards and totals" },
];
const ROLE_FIELD: FieldDef = { name: "role", label: "Team", type: "select", required: true, options: ROLES };
const ADD_FIELDS: FieldDef[] = [
  { name: "email", label: "Email of an existing, confirmed account", required: true },
  ROLE_FIELD,
  REASON_FIELD,
];
const CHANGE_FIELDS: FieldDef[] = [ROLE_FIELD, REASON_FIELD];
const ROLE_NAME: Record<string, string> = Object.fromEntries(
  ROLES.map(({ value, label }) => [value, label.split(":")[0]]),
);

type Change = { operator: PlatformOperator; active: boolean; role?: boolean; authenticator?: boolean };

const AUTHENTICATOR: Record<PlatformOperator["secondFactor"], string> = {
  NONE: "Not set up",
  PENDING: "Being set up",
  ENROLLED: "Set up",
};

export default function PlatformOperatorsPage() {
  const refresh = useRefresh();
  const { data: me } = useMe();
  const manage = me?.permissions.includes("PLATFORM_OPERATOR_MANAGE") ?? false;
  const reset = me?.permissions.includes("PLATFORM_SECOND_FACTOR_RESET") ?? false;
  const superAdmin = manage;
  const [adding, setAdding] = useState(false);
  const [resettingAccount, setResettingAccount] = useState(false);
  const [change, setChange] = useState<Change | null>(null);
  const { data, error } = useQuery({
    queryKey: ["/platform/operators"],
    queryFn: () => api.get<PlatformOperator[]>("/platform/operators"),
  });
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
        {manage && <Button onClick={() => setAdding(true)}>Add operator</Button>}
      </PageHeader>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <div className="overflow-x-auto">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Operator</TableHead>
                <TableHead>Team</TableHead>
                <TableHead>State</TableHead>
                <TableHead>Authenticator</TableHead>
                <TableHead>Added</TableHead>
                <TableHead>Last action</TableHead>
                <TableHead className="text-right">Actions</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((operator) => (
                <TableRow key={operator.userId}>
                  <TableCell>
                    <div className="font-medium">{operator.fullName}</div>
                    <div className="text-sm [overflow-wrap:anywhere] text-muted-foreground">{operator.email}</div>
                  </TableCell>
                  <TableCell>{ROLE_NAME[operator.role] ?? operator.role}</TableCell>
                  <TableCell>
                    <StatusBadge status={operator.deactivatedAt ? "DEACTIVATED" : "ACTIVE"} />
                  </TableCell>
                  <TableCell className="whitespace-nowrap">{AUTHENTICATOR[operator.secondFactor]}</TableCell>
                  <TableCell>
                    <div className="whitespace-nowrap">{formatDate(operator.addedAt)}</div>
                    {operator.addedBy && (
                      <div className="text-sm [overflow-wrap:anywhere] text-muted-foreground">by {operator.addedBy}</div>
                    )}
                  </TableCell>
                  <TableCell className="whitespace-nowrap">{operator.lastActivity ? formatDate(operator.lastActivity) : "None"}</TableCell>
                  <TableCell className="text-right min-w-36 whitespace-normal [&>*]:m-0.5">
                    <RecordLink href={`/platform/audit-logs?q=${encodeURIComponent(operator.email)}`}>Activity</RecordLink>
                    {manage && (
                      <>
                        <Button size="sm" variant="outline" onClick={() => setChange({ operator, active: true, role: true })}>
                          Change team
                        </Button>
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => setChange({ operator, active: !!operator.deactivatedAt })}
                        >
                          {operator.deactivatedAt ? "Reactivate" : "Deactivate"}
                        </Button>
                      </>
                    )}
                        {reset &&
                      operator.secondFactor !== "NONE" &&
                      (superAdmin || (operator.role !== "SUPER_ADMIN" && operator.userId !== me?.user.id)) && (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => setChange({ operator, active: true, authenticator: true })}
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
      )}
      {resettingAccount && (
        <RecordDialog
          title="Reset a customer's authenticator"
          fields={[{ name: "email", label: "Email", required: true }, REASON_FIELD]}
          extra={
            <p className="text-sm text-muted-foreground">
              For someone their own organisation cannot help, such as its only owner. Make sure it is really them
              asking. They are told by email, and sign in with their password alone until they set it up again.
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
          title="Add operator"
          fields={ADD_FIELDS}
          record={{ role: "READ_ONLY_AUDITOR" }}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post("/platform/operators", values);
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
                ? `Change team of ${change.operator.email}`
                : `${change.active ? "Reactivate" : "Deactivate"} ${change.operator.email}`
          }
          fields={change.role ? CHANGE_FIELDS : [REASON_FIELD]}
          record={{ role: change.operator.role }}
          extra={
            change.authenticator ? (
              <p className="text-sm text-muted-foreground">
                For a lost phone. They are told by email, and sign in with their password alone until they set up a
                new authenticator app.
              </p>
            ) : undefined
          }
          onClose={() => setChange(null)}
          onSubmit={async ({ reason, role }) => {
            if (change.authenticator) {
              await api.post(`/platform/operators/${change.operator.userId}/second-factor/reset`, { reason });
              await refresh();
              return;
            }
            await api.put(`/platform/operators/${change.operator.userId}`, {
              reason,
              role: role ?? change.operator.role,
              active: change.role ? !change.operator.deactivatedAt : change.active,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
