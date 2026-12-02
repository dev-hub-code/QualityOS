"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { salesTime } from "@/components/platform/sales-parts";
import { SECURITY } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { progress } from "@/lib/security";
import type { AccessReview } from "@/lib/types";

export default function AccessReviewsPage() {
  const router = useRouter();
  const starts = usePermission("CC_ACCESS_REVIEW_MANAGE");
  const [starting, setStarting] = useState(false);
  const path = `${SECURITY}/access-reviews`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<AccessReview[]>(path) });
  const open = data?.some((review) => review.status === "OPEN");
  return (
    <div className="space-y-6">
      <PageHeader
        title="Access reviews"
        subtitle="Every role every operator holds, kept or revoked by someone other than them. Revoking ends the role at once."
      >
        {starts && !open && <Button onClick={() => setStarting(true)}>Start a review</Button>}
      </PageHeader>
      <Section title="Reviews">
        {!data ? (
          <QueryState error={error} />
        ) : data.length === 0 ? (
          <p className="text-sm text-muted-foreground">No reviews yet.</p>
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Review</TableHead>
                <TableHead>Status</TableHead>
                <TableHead>Decided</TableHead>
                <TableHead>Revoked</TableHead>
                <TableHead>Due</TableHead>
                <TableHead>Started</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {data.map((review) => (
                <TableRow key={review.id}>
                  <TableCell className="font-medium">
                    <Link href={`/platform/access-reviews/${review.id}`} className="hover:underline">
                      <span className="mr-2 text-muted-foreground">{review.number}</span>
                      {review.name}
                    </Link>
                  </TableCell>
                  <TableCell><StatusBadge status={review.status} /></TableCell>
                  <TableCell>{review.decided} of {review.items} ({progress(review.decided, review.items)}%)</TableCell>
                  <TableCell>{review.revoked}</TableCell>
                  <TableCell>{review.dueOn ? formatCalendarDay(review.dueOn) : "—"}</TableCell>
                  <TableCell>{review.startedBy}, {salesTime(review.startedAt)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Section>
      {starting && (
        <RecordDialog
          title="Start a review"
          fields={[{ name: "name", label: "Name", required: true }, { name: "dueOn", label: "Due by", type: "date" }]}
          onClose={() => setStarting(false)}
          onSubmit={async (values) => {
            const started = await api.post<{ review: AccessReview }>(path, { ...values, dueOn: values.dueOn || null });
            router.push(`/platform/access-reviews/${started.review.id}`);
          }}
        />
      )}
    </div>
  );
}
