"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { PipelineSteps } from "@/components/platform/pipeline-parts";
import { DEAL_STATUSES } from "@/lib/pipelines";
import {
  PageHeader,
  QueryState,
  Section,
  useRefresh,
} from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { DiscountLimit, StageWeight } from "@/lib/types";

const APPROVER: Record<string, string> = {
  CC_DISCOUNT_APPROVE: "A Sales Manager",
  PLATFORM_BILLING_MANAGE: "Finance",
};

const STAGE: Record<string, string> = {
  PROSPECTING: "Prospecting",
  DEMO: "Demo",
  PROPOSAL: "Proposal",
  NEGOTIATION: "Negotiation",
};

/** Discount limits, and the stage weights behind a pipeline forecast. */
export default function SalesSettingsPage() {
  const manage = usePermission("CC_DECISION_RULE_MANAGE");
  const salesWork = usePermission("CC_SALES_WORK");
  const salesAll = usePermission("CC_SALES_VIEW_ALL");
  const salesManage = usePermission("CC_SALES_MANAGE");
  const sales = salesWork || salesAll;
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader
        title="Sales settings"
        subtitle="When a discount needs approval, and how likely a deal at each stage is to be won."
      />
      {(manage || sales) && <DiscountLimits manage={manage} />}
      {(sales || salesManage) && <StageWeights manage={salesManage} />}
      {(sales || salesManage) && (
        <PipelineSteps
          pipeline="OPPORTUNITY"
          statuses={DEAL_STATUSES}
          manage={salesManage}
          title="Steps within each stage"
          intro="Steps of your own within an open stage, such as Legal review within Negotiation. A deal entering a stage starts at its first step. Discount approvals and winning a deal still follow the stage."
        />
      )}
    </div>
  );
}

/** The limits above which a discount needs each approval. Every limit it is above applies. */
function DiscountLimits({ manage }: { manage: boolean }) {
  const refresh = useRefresh();
  const [editing, setEditing] = useState<DiscountLimit | null>(null);
  const path = "/control-center/sales/discount-limits";
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<DiscountLimit[]>(path),
  });
  return (
    <>
      <Section title="Discount limits">
        <p className="mb-3 text-sm text-muted-foreground">
          A discount up to the lowest limit needs nobody. Above each limit it
          needs that approval too, from someone other than whoever asks.
        </p>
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
                  <TableCell className="font-medium">
                    {limit.ruleName}
                  </TableCell>
                  <TableCell>{limit.abovePercent}%</TableCell>
                  <TableCell>
                    {APPROVER[limit.approverPermission] ??
                      limit.approverPermission}
                  </TableCell>
                  <TableCell className="text-right">
                    {manage && (
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => setEditing(limit)}
                      >
                        Change
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <p className="mt-3 text-xs text-muted-foreground">
          A change applies to proposals submitted from now on. One already
          waiting keeps the approvals it asked for.
        </p>
      </Section>
      {editing && (
        <RecordDialog
          title={`Change ${editing.ruleName}`}
          fields={[
            {
              name: "abovePercent",
              label: "Needed above (%)",
              type: "decimal",
              required: true,
            },
            REASON_FIELD,
          ]}
          record={{ abovePercent: String(editing.abovePercent) }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/${editing.ruleId}`, {
              ...values,
              version: editing.version,
            });
            await refresh();
          }}
        />
      )}
    </>
  );
}

/** How likely a deal at each open stage is to be won: the Sales dataset's weighted value, for a pipeline forecast. */
function StageWeights({ manage }: { manage: boolean }) {
  const refresh = useRefresh();
  const [editing, setEditing] = useState<StageWeight | null>(null);
  const path = "/control-center/sales/stage-weights";
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<StageWeight[]>(path),
  });
  return (
    <Section title="Stage weights">
      <p className="mb-3 text-sm text-muted-foreground">
        A deal&apos;s weighted value is its value times its stage&apos;s weight:
        in full once won, nothing once lost. Add it up by expected close month
        for a pipeline forecast.
      </p>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <Table aria-label="Stage weights">
          <TableHeader>
            <TableRow>
              <TableHead>Stage</TableHead>
              <TableHead>Weight</TableHead>
              <TableHead />
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.map((weight) => (
              <TableRow key={weight.stage}>
                <TableCell className="font-medium">
                  {STAGE[weight.stage] ?? weight.stage}
                </TableCell>
                <TableCell>{weight.weightPercent}%</TableCell>
                <TableCell className="text-right">
                  {manage && (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => setEditing(weight)}
                    >
                      Change
                    </Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      <p className="mt-3 text-xs text-muted-foreground">
        A later stage is never weighted below an earlier one.
      </p>
      {editing && (
        <RecordDialog
          title={`Change ${STAGE[editing.stage] ?? editing.stage}`}
          fields={[
            {
              name: "weightPercent",
              label: "Weight (%)",
              type: "decimal",
              required: true,
            },
            REASON_FIELD,
          ]}
          record={{ weightPercent: String(editing.weightPercent) }}
          onClose={() => setEditing(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/${editing.stage}`, {
              ...values,
              version: editing.version,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
