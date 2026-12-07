"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { formatMoney } from "@/components/billing/subscription-banner";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import {
  heldStatusText,
  waitingFirst,
  type HeldAction,
  type RefundLimit,
} from "@/lib/held-actions";

/**
 * Refunds and credit notes above the limit, or changes to a plan organisations are on, waiting for a second person,
 * and what became of those decided. With an organisation, its own; without, those of plans.
 */
export function HeldActions({
  tenantId,
  showLimit = false,
}: {
  tenantId?: string;
  showLimit?: boolean;
}) {
  const path = `/platform/held-actions${tenantId ? `?tenantId=${tenantId}` : ""}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<HeldAction[]>(path),
  });
  return (
    <Section title="Waiting for approval">
      {showLimit && <RefundLimitLine />}
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          Nothing has waited for a second person.
        </p>
      ) : (
        <ul className="space-y-2 text-sm" aria-label="Held for approval">
          {waitingFirst(data).map((action) => (
            <li key={action.id} className="rounded-xl border p-3">
              <div className="font-medium">{action.summary}</div>
              <div className="text-xs text-muted-foreground">
                Asked by {action.requestedBy},{" "}
                {formatDateTime(action.createdAt)}
              </div>
              <div
                className={action.status === "FAILED" ? "text-destructive" : ""}
              >
                {heldStatusText(action)}
                {action.status === "WAITING" && action.approvalId && (
                  <>
                    {" "}
                    <Link
                      className="underline"
                      href={`/platform/approvals/${action.approvalId}`}
                    >
                      Open the approval
                    </Link>
                  </>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
    </Section>
  );
}

/** The amount above which a refund or credit note waits. Only a Super Admin changes it; the server says so to anyone else. */
function RefundLimitLine() {
  const refresh = useRefresh();
  const billing = usePermission("PLATFORM_BILLING_MANAGE");
  const [changing, setChanging] = useState(false);
  const { data } = useQuery({
    queryKey: ["/platform/refund-limit"],
    queryFn: () => api.get<RefundLimit>("/platform/refund-limit"),
  });
  if (!data) return null;
  return (
    <div className="mb-3 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
      <span>
        Credit notes and refunds above {formatMoney(data.amount)} wait for a
        second Billing Admin or a Super Admin.
      </span>
      {billing && (
        <Button size="sm" variant="outline" onClick={() => setChanging(true)}>
          Change the refund limit
        </Button>
      )}
      {changing && (
        <RecordDialog
          title="Refund limit"
          fields={[
            {
              name: "amount",
              label: "Amount (₹)",
              type: "decimal",
              required: true,
            },
            REASON_FIELD,
          ]}
          record={{ amount: String(data.amount) }}
          onClose={() => setChanging(false)}
          onSubmit={async (values) => {
            await api.put("/platform/refund-limit", {
              version: data.version,
              amount: values.amount,
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
