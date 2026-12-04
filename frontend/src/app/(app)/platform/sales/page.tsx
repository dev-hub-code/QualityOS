"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { PipelineBoard } from "@/components/platform/pipeline-parts";
import {
  useOrganisationOptions,
  ViewTabs,
} from "@/components/platform/sales-parts";
import {
  PageHeader,
  QueryState,
  Section,
  StatusBadge,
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
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { DEAL_STATUSES } from "@/lib/pipelines";
import { rupees, STAGE_LABEL } from "@/lib/sales";
import type { SalesOpportunity, SalesStage } from "@/lib/types";

function Stages({
  view,
  stage,
  choose,
}: {
  view: string;
  stage: string;
  choose: (stage: string) => void;
}) {
  const path = `/control-center/sales/pipeline?view=${view}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<SalesStage[]>(path),
  });
  if (!data) return <QueryState error={error} />;
  return (
    <div className="grid grid-cols-2 gap-3 md:grid-cols-6">
      {data.map((entry) => (
        <button
          key={entry.stage}
          type="button"
          aria-pressed={stage === entry.stage}
          onClick={() => choose(stage === entry.stage ? "OPEN" : entry.stage)}
          className={`rounded-xl border p-3 text-left ${stage === entry.stage ? "border-primary bg-primary/5" : "bg-white/70"}`}
        >
          <p className="text-xs text-muted-foreground">
            {STAGE_LABEL[entry.stage]}
          </p>
          <p className="text-lg font-semibold">{entry.deals}</p>
          <p className="text-xs">{rupees(entry.value)}</p>
        </button>
      ))}
    </div>
  );
}

function Deals({
  view,
  stage,
  search,
}: {
  view: string;
  stage: string;
  search: string;
}) {
  const params = new URLSearchParams({
    view,
    stage,
    size: "50",
    ...(search.trim() && { search: search.trim() }),
  });
  const path = `/control-center/sales/opportunities?${params}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<PageResponse<SalesOpportunity>>(path),
    placeholderData: keepPreviousData,
  });
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0)
    return <p className="text-sm text-muted-foreground">No deals.</p>;
  return (
    <div className="overflow-x-auto">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Deal</TableHead>
            <TableHead>Company</TableHead>
            <TableHead>Stage</TableHead>
            <TableHead>Value</TableHead>
            <TableHead>Expected close</TableHead>
            <TableHead>Owner</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.items.map((deal) => (
            <TableRow key={deal.id}>
              <TableCell className="max-w-72 font-medium">
                <Link
                  href={`/platform/sales/opportunities/${deal.id}`}
                  className="hover:underline"
                >
                  <span className="mr-2 text-muted-foreground">
                    {deal.number}
                  </span>
                  {deal.name}
                </Link>
              </TableCell>
              <TableCell className="max-w-48 truncate">
                {deal.company}
              </TableCell>
              <TableCell>
                <StatusBadge
                  status={deal.stage}
                  label={STAGE_LABEL[deal.stage]}
                />
              </TableCell>
              <TableCell>{rupees(deal.value)}</TableCell>
              <TableCell>{deal.expectedCloseOn ?? "—"}</TableCell>
              <TableCell>{deal.ownerName}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {data.totalItems > data.items.length && (
        <p className="mt-2 text-xs text-muted-foreground">
          Showing {data.items.length} of {data.totalItems}. Narrow the search to
          see others.
        </p>
      )}
    </div>
  );
}

/** Deals by stage, of whoever's the caller may see. */
export default function SalesPipelinePage() {
  const router = useRouter();
  const works = usePermission("CC_SALES_WORK");
  const organisations = useOrganisationOptions();
  const [view, setView] = useState("MINE");
  const [stage, setStage] = useState("OPEN");
  const [search, setSearch] = useState("");
  const [creating, setCreating] = useState(false);
  const [layout, setLayout] = useState<"LIST" | "BOARD">("LIST");
  return (
    <div className="space-y-6">
      <PageHeader
        title="Pipeline"
        subtitle="Open deals by stage. A deal is won when its customer accepts a proposal."
      >
        <div className="flex gap-1" role="group" aria-label="Show as">
          {(["LIST", "BOARD"] as const).map((value) => (
            <Button
              key={value}
              variant={layout === value ? "default" : "outline"}
              aria-pressed={layout === value}
              onClick={() => setLayout(value)}
            >
              {value === "LIST" ? "List" : "Board"}
            </Button>
          ))}
        </div>
        {works && <Button onClick={() => setCreating(true)}>New deal</Button>}
      </PageHeader>
      <ViewTabs view={view} setView={setView} />
      <Stages view={view} stage={stage} choose={setStage} />
      {layout === "BOARD" ? (
        <Section title="Open deals by step">
          <PipelineBoard
            pipeline="OPPORTUNITY"
            statuses={DEAL_STATUSES}
            query={{ view }}
            works={works}
            hrefOf={(card) => `/platform/sales/opportunities/${card.id}`}
            money={rupees}
            empty="No open deals."
          />
        </Section>
      ) : (
        <Section
          title={
            stage === "OPEN" ? "Open deals" : `${STAGE_LABEL[stage]} deals`
          }
        >
          <div className="mb-3 max-w-xs space-y-1.5">
            <Label htmlFor="deal-search">Number or words</Label>
            <Input
              id="deal-search"
              value={search}
              onChange={(event) => setSearch(event.target.value)}
            />
          </div>
          <Deals view={view} stage={stage} search={search} />
        </Section>
      )}
      {creating && (
        <RecordDialog
          title="New deal"
          fields={[
            { name: "name", label: "Deal", required: true },
            { name: "company", label: "Company", required: true },
            {
              name: "value",
              label: "Value a year (₹)",
              type: "decimal",
              required: true,
            },
            {
              name: "expectedCloseOn",
              label: "Expected to close",
              type: "date",
            },
            ...(organisations.length > 0
              ? [
                  {
                    name: "tenantId",
                    label: "Organisation, if already a customer",
                    type: "select" as const,
                    options: organisations,
                  },
                ]
              : []),
          ]}
          onClose={() => setCreating(false)}
          onSubmit={async (values) => {
            const deal = await api.post<SalesOpportunity>(
              "/control-center/sales/opportunities",
              {
                ...values,
                tenantId: values.tenantId || null,
                expectedCloseOn: values.expectedCloseOn || null,
              },
            );
            router.push(`/platform/sales/opportunities/${deal.id}`);
          }}
        />
      )}
    </div>
  );
}
