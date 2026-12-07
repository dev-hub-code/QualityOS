"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { FollowUpDialog, HealthBadge } from "@/components/platform/customer-health";
import { PageHeader, QueryState, RecordLink } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { HEALTH_PAGE_SIZE, healthListPath, sinceText } from "@/lib/customer-health";
import type { CustomerHealth, CustomerHealthList } from "@/lib/types";

const SELECT_CLASS = "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

/** Every paying organisation's health, worst first: why, since when, and who follows it up. */
export default function CustomerHealthPage() {
  const manage = usePermission("PLATFORM_CUSTOMER_MANAGE");
  const [level, setLevel] = useState("AT_RISK");
  const [search, setSearch] = useState("");
  const [followUp, setFollowUp] = useState("");
  const [page, setPage] = useState(0);
  const [following, setFollowing] = useState<CustomerHealth | null>(null);
  const path = healthListPath(level, search, followUp, page);
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<CustomerHealthList>(path),
    placeholderData: keepPreviousData,
  });
  const choose = (change: () => void) => {
    change();
    setPage(0);
  };
  const levels = [
    ["AT_RISK", "At risk", data?.counts.atRisk],
    ["WATCH", "Watch", data?.counts.watch],
    ["HEALTHY", "Healthy", data?.counts.healthy],
    ["", "All", data ? data.counts.atRisk + data.counts.watch + data.counts.healthy : undefined],
  ] as const;
  return (
    <div className="space-y-6">
      <PageHeader
        title="Customer health"
        subtitle="Paying organisations, worked out each day. Nobody using it for 14 days, an overdue invoice, or a cancellation ending within 30 days puts one at risk; so do two of: activity down by half, a support ticket past its target, under a quarter of its seats used."
      />
      <div className="flex flex-wrap items-end gap-3">
        <div className="flex gap-1" role="group" aria-label="Health">
          {levels.map(([value, label, count]) => (
            <Button
              key={label}
              variant={level === value ? "default" : "outline"}
              aria-pressed={level === value}
              onClick={() => choose(() => setLevel(value))}
            >
              {label}
              {count !== undefined && ` (${count})`}
            </Button>
          ))}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="health-search">Organisation</Label>
          <Input
            id="health-search"
            type="search"
            value={search}
            onChange={(event) => choose(() => setSearch(event.target.value))}
          />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="health-follow-up">Followed up by</Label>
          <select
            id="health-follow-up"
            className={SELECT_CLASS}
            value={followUp}
            onChange={(event) => choose(() => setFollowUp(event.target.value))}
          >
            <option value="">Anyone or nobody</option>
            <option value="MINE">Me</option>
            <option value="NOBODY">Nobody yet</option>
          </select>
        </div>
      </div>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <>
          <div className="overflow-x-auto">
            <Table aria-label="Customer health">
              <TableHeader>
                <TableRow>
                  <TableHead>Organisation</TableHead>
                  <TableHead>Health</TableHead>
                  <TableHead>Why</TableHead>
                  <TableHead>Followed up by</TableHead>
                  <TableHead />
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={5} className="text-muted-foreground">
                      No organisation matches.
                    </TableCell>
                  </TableRow>
                )}
                {data.items.map((health) => (
                  <TableRow key={health.tenantId}>
                    <TableCell>
                      <RecordLink href={`/platform/organisations/${health.tenantId}`}>{health.organisation}</RecordLink>
                      {health.plan && <div className="text-xs text-muted-foreground">{health.plan}</div>}
                    </TableCell>
                    <TableCell>
                      <HealthBadge health={health} />
                      <div className="text-xs whitespace-nowrap text-muted-foreground">
                        {sinceText(health.level, health.levelSince)}
                      </div>
                    </TableCell>
                    <TableCell className="text-sm">
                      {health.reasons.map((reason) => reason.label).join("; ") || "–"}
                    </TableCell>
                    <TableCell className="text-sm">
                      {health.followUp ? (
                        <>
                          {health.followUp.name}
                          {health.followUp.note && (
                            <div className="text-xs text-muted-foreground">{health.followUp.note}</div>
                          )}
                        </>
                      ) : (
                        "–"
                      )}
                    </TableCell>
                    <TableCell className="text-right">
                      {manage && health.level !== "HEALTHY" && (
                        <Button size="sm" variant="outline" onClick={() => setFollowing(health)}>
                          {health.followUp ? "Change" : "Take it on"}
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          <div className="flex gap-2">
            <Button variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>
              Previous
            </Button>
            <Button
              variant="outline"
              disabled={(page + 1) * HEALTH_PAGE_SIZE >= data.total}
              onClick={() => setPage(page + 1)}
            >
              Next
            </Button>
          </div>
        </>
      )}
      {following && <FollowUpDialog health={following} onClose={() => setFollowing(null)} />}
    </div>
  );
}
