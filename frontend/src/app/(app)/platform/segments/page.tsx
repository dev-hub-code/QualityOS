"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { salesTime } from "@/components/platform/sales-parts";
import { PageHeader, QueryState } from "@/components/records/parts";
import { buttonVariants } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { api } from "@/lib/api";
import { ANALYTICS } from "@/lib/datasets";
import type { Segment } from "@/lib/types";

export default function SegmentsPage() {
  const { data: segments, error } = useQuery({
    queryKey: [`${ANALYTICS}/segments`],
    queryFn: () => api.get<Segment[]>(`${ANALYTICS}/segments`),
  });
  return (
    <div className="space-y-6">
      <PageHeader
        title="Segments"
        subtitle="Groups of organisations, by conditions on a dataset open to you. Use them to narrow a report. Yours, and those others share."
      >
        <Link className={buttonVariants()} href="/platform/segments/new">
          New segment
        </Link>
      </PageHeader>
      {!segments ? (
        <QueryState error={error} />
      ) : segments.length === 0 ? (
        <p className="text-sm text-muted-foreground">No segments yet.</p>
      ) : (
        <div className="overflow-x-auto">
          <Table aria-label="Segments">
            <TableHeader>
              <TableRow>
                <TableHead>Segment</TableHead>
                <TableHead>Dataset</TableHead>
                <TableHead>Made by</TableHead>
                <TableHead>Changed</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {segments.map((segment) => (
                <TableRow key={segment.id}>
                  <TableCell>
                    <Link className="font-medium underline-offset-4 hover:underline" href={`/platform/segments/${segment.id}`}>
                      {segment.name}
                    </Link>
                    <div className="text-xs text-muted-foreground">
                      {segment.number}
                      {segment.shared && " · Shared"}
                      {!segment.readable && " · Its dataset is not open to you"}
                    </div>
                  </TableCell>
                  <TableCell>{segment.datasetName}</TableCell>
                  <TableCell>{segment.mine ? "You" : segment.owner}</TableCell>
                  <TableCell>{salesTime(segment.updatedAt)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  );
}
