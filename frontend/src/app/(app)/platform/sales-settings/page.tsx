"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { PageHeader, QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { DiscountLimit } from "@/lib/types";

const APPROVER: Record<string, string> = {
  CC_DISCOUNT_APPROVE: "A Sales Manager",
  PLATFORM_BILLING_MANAGE: "Finance",
};

/** The limits above which a discount needs each approval. Every limit it is above applies. */
export default function SalesSettingsPage() {
  const refresh = useRefresh();
  const manage = usePermission("CC_DECISION_RULE_MANAGE");
  const [editing, setEditing] = useState<DiscountLimit | null>(null);
  const path = "/control-center/sales/discount-limits";
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<DiscountLimit[]>(path) });
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader
        title="Discount limits"
        subtitle="A discount up to the lowest limit needs nobody. Above each limit it needs that approval too, from someone other than whoever asks."
      />
      <Section title="Limits">
        {!data ? (
          <QueryState error={error} />
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Approval</TableHead>
                <TableHead>Needed above</TableHead>
                <TableHead>Given by</TableHead>
                <TableHead />
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((limit) => (
                <TableRow key={limit.ruleId}>
                  <TableCell className="font-medium">{limit.ruleName}</TableCell>
                  <TableCell>{limit.abovePercent}%</TableCell>
                  <TableCell>{APPROVER[limit.approverPermission] ?? limit.approverPermission}</TableCell>
                  <TableCell className="text-right">
                    {manage && <Button size="sm" variant="outline" onClick={() => setEditing(limit)}>Change</Button>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <p className="mt-3 text-xs text-muted-foreground">
          A change applies to proposals submitted from now on. One already waiting keeps the approvals it asked for.
        </p>
      </Section>
      {editing && (
        <RecordDialog
          title={`Change ${editing.ruleName}`}
          fields={[{ name: "abovePercent", label: "Needed above (%)", type: "decimal", required: true }, REASON_FIELD]}
          record={{ abovePercent: String(editing.abovePercent) }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/${editing.ruleId}`, { ...values, version: editing.version });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
