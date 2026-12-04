"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { RecordLink, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { endingSoon, standing } from "@/lib/privileged-roles";
import type { PrivilegedRoleItem } from "@/lib/types";

const PATH = "/control-center/roles/privileged-holders";

/**
 * Privileged roles, for a Super Admin: each is given only once another Super Admin approves, and, but for Super Admin,
 * held for 90 days. Renewing asks for approval the same way.
 */
export function PrivilegedRoles() {
  const refresh = useRefresh();
  const [renewing, setRenewing] = useState<PrivilegedRoleItem | null>(null);
  const { data = [] } = useQuery({ queryKey: [PATH], queryFn: () => api.get<PrivilegedRoleItem[]>(PATH) });
  return (
    <Section title="Privileged roles">
      <p className="mb-3 text-sm text-muted-foreground">
        A privileged role is given only when a second Super Admin approves it. Except Super Admin, it is held for 90 days;
        its holder and the Super Admins are told 14 and 3 days before it ends.
      </p>
      {data.length === 0 ? (
        <p className="text-sm text-muted-foreground">No privileged role is held for a time, or waiting.</p>
      ) : (
        <div className="overflow-x-auto">
          <Table aria-label="Privileged roles">
            <TableHeader>
              <TableRow>
                <TableHead>Person</TableHead>
                <TableHead>Role</TableHead>
                <TableHead>Standing</TableHead>
                <TableHead className="text-right" />
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((item) => (
                <TableRow key={item.id ?? `${item.employeeId}-${item.roleCode}`}>
                  <TableCell className="font-medium">
                    <RecordLink href={`/platform/employees/${item.employeeId}`}>{item.employeeName}</RecordLink>
                  </TableCell>
                  <TableCell>{item.roleName}</TableCell>
                  <TableCell className={endingSoon(item) ? "font-medium text-destructive" : undefined}>
                    {standing(item)}
                    {item.waitingApprovalId && (
                      <span className="block text-xs">
                        <RecordLink href={`/platform/approvals/${item.waitingApprovalId}`}>
                          Open {item.waitingApproval}
                        </RecordLink>
                      </span>
                    )}
                  </TableCell>
                  <TableCell className="text-right">
                    {item.id && !item.waitingKind && (
                      <Button size="sm" variant="outline" onClick={() => setRenewing(item)}>
                        Renew {item.roleName} for {item.employeeName}
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {renewing && (
        <RecordDialog
          title={`Renew ${renewing.roleName} for ${renewing.employeeName}`}
          fields={[REASON_FIELD]}
          onClose={() => setRenewing(null)}
          onSubmit={async (values) => {
            await api.post(`${PATH}/${renewing.id}/renew`, { reason: values.reason });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
