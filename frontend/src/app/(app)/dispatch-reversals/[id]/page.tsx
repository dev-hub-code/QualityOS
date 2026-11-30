"use client";

import { formatCalendarDay, today } from "@/lib/dates";
import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import {
  Details,
  PageHeader,
  QueryState,
  RecordLink,
  Section,
  StatusBadge,
  useRefresh,
} from "@/components/records/parts";
import { StartInspectionDialog } from "@/components/inspections/start-inspection-dialog";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatEntered, type FieldDef } from "@/lib/record-form";
import type { DispatchReturn } from "@/lib/types";
import { useConfirm } from "@/components/ui/confirm-dialog";

const RECEIVE_FIELDS: FieldDef[] = [{ name: "receivedOn", label: "Date received", type: "date", required: true }];

export default function DispatchReversalPage() {
  const confirm = useConfirm();
  const { id } = useParams<{ id: string }>();
  const path = `/dispatch-reversals/${id}`;
  const canInspect = usePermission("INSPECTION_CREATE");
  const canManage = usePermission("TRACEABILITY_MANAGE");
  const canSeeNcrs = usePermission("NCR_VIEW");
  const refresh = useRefresh();
  const [inspecting, setInspecting] = useState<string | null>(null);
  const [receiving, setReceiving] = useState(false);
  const { data: reversal, error } = useQuery({ queryKey: [path], queryFn: () => api.get<DispatchReturn>(path) });
  if (!reversal) return <QueryState error={error} />;
  return (
    <div className="space-y-6">
      <PageHeader
        title={reversal.reversalNumber}
        subtitle={
          <span className="flex flex-wrap items-center gap-2">
            <StatusBadge status={reversal.status} />
            {reversal.returnReference}
          </span>
        }
      />
      {canManage && reversal.status === "EXPECTED" && (
        <div className="flex flex-wrap gap-2">
          <Button onClick={() => setReceiving(true)}>Mark received</Button>
          <Button variant="outline" onClick={() =>
              confirm({
                title: "Cancel this return?",
                description: "The return is cancelled and nothing is received against it. This cannot be undone.",
                confirmLabel: "Cancel return",
                danger: true,
              }).then((ok) => {
                if (ok) void api.post(`${path}/cancel`).then(refresh);
              })
            }>
            Cancel return
          </Button>
        </div>
      )}
      {receiving && (
        <RecordDialog
          title="Goods received"
          fields={RECEIVE_FIELDS}
          record={{ receivedOn: today() }}
          onClose={() => setReceiving(false)}
          onSubmit={(values) => api.post(`${path}/receive`, values).then(refresh)}
        />
      )}
      <Section title="Details">
        <Details
          items={[
            ["Dispatch", reversal.dispatchNumber],
            ["Customer", reversal.customerName],
            [reversal.status === "EXPECTED" ? "Expected on" : "Date received", formatCalendarDay(reversal.reversalDate)],
            ["Reason", reversal.reason],
            [
              "NCR",
              reversal.ncrId &&
                (canSeeNcrs ? (
                  <RecordLink href={`/ncrs/${reversal.ncrId}`}>{reversal.ncrNumber}</RecordLink>
                ) : (
                  reversal.ncrNumber
                )),
            ],
            ["Recorded by", reversal.recordedByName],
          ]}
        />
      </Section>
      <Section title="Returned goods">
        <ul className="divide-y text-sm">
          {reversal.items.map((item) => (
            <li key={item.id} className="flex flex-wrap items-center justify-between gap-3 py-2">
              <span>
                {item.batchNumber} · {item.productCode} × {formatEntered(item.quantity, item.unit, item.entered)}
                {item.serialNumbers.length > 0 && ` · ${item.serialNumbers.join(", ")}`}
              </span>
              <span className="flex items-center gap-2">
                <StatusBadge status={item.disposition ?? item.status} />
                {canInspect && item.status === "RETURN_RECEIVED" && (
                  <Button size="sm" onClick={() => setInspecting(item.id)}>
                    Inspect
                  </Button>
                )}
              </span>
            </li>
          ))}
        </ul>
      </Section>
      {inspecting && (
        <StartInspectionDialog
          title="Inspect returned goods"
          subject={{ returnItemId: inspecting }}
          onClose={() => setInspecting(null)}
        />
      )}
    </div>
  );
}
