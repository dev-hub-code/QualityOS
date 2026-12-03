"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { salesTime } from "@/components/platform/sales-parts";
import { Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import type { CeilingReviewItem } from "@/lib/types";

const PATH = "/control-center/roles/ceiling-review";

/** Privileged roles someone other than a Super Admin gave, for a Super Admin to keep or remove. Shown only to them. */
export function CeilingReview() {
  const refresh = useRefresh();
  const [deciding, setDeciding] = useState<{ item: CeilingReviewItem; decision: "KEEP" | "REMOVE" } | null>(null);
  const { data = [] } = useQuery({ queryKey: [PATH], queryFn: () => api.get<CeilingReviewItem[]>(PATH) });
  if (data.length === 0) return null;
  return (
    <Section title="Privileged roles to review">
      <p className="mb-3 text-sm text-muted-foreground">
        These people hold a privileged role that someone other than a Super Admin gave them. Keep each one, or remove it.
      </p>
      <div className="overflow-x-auto">
        <Table aria-label="Privileged roles to review">
          <TableHeader>
            <TableRow>
              <TableHead>Person</TableHead>
              <TableHead>Role</TableHead>
              <TableHead>Given by</TableHead>
              <TableHead className="text-right">Decide</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.map((item) => (
              <TableRow key={item.id}>
                <TableCell>
                  <div className="font-medium">{item.employeeName}</div>
                  <div className="text-xs text-muted-foreground">{item.email}</div>
                </TableCell>
                <TableCell>{item.roleName}</TableCell>
                <TableCell>
                  {item.grantedBy ?? "Not known"}, {salesTime(item.grantedAt)}
                </TableCell>
                <TableCell className="space-x-1 text-right">
                  <Button size="sm" variant="outline" onClick={() => setDeciding({ item, decision: "KEEP" })}>Keep</Button>
                  <Button size="sm" variant="ghost" onClick={() => setDeciding({ item, decision: "REMOVE" })}>Remove</Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {deciding && (
        <RecordDialog
          title={`${deciding.decision === "KEEP" ? "Keep" : "Remove"} ${deciding.item.roleName} for ${deciding.item.employeeName}`}
          fields={[REASON_FIELD]}
          onClose={() => setDeciding(null)}
          onSubmit={async (values) => {
            await api.post(`${PATH}/${deciding.item.id}`, { decision: deciding.decision, reason: values.reason });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
