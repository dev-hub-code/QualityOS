"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { salesTime, useFailure } from "@/components/platform/sales-parts";
import { SECURITY, Tabs } from "@/components/platform/security-parts";
import { Details, PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { progress } from "@/lib/security";
import type { AccessReview, AccessReviewItem } from "@/lib/types";

export default function AccessReviewPage() {
  const { reviewId } = useParams<{ reviewId: string }>();
  const refresh = useRefresh();
  const manages = usePermission("CC_ACCESS_REVIEW_MANAGE");
  const { failure, attempt } = useFailure();
  const [show, setShow] = useState("WAITING");
  const [revoking, setRevoking] = useState<AccessReviewItem | null>(null);
  const path = `${SECURITY}/access-reviews/${reviewId}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<{ review: AccessReview; items: AccessReviewItem[] }>(path),
  });
  if (!data) return <QueryState error={error} />;
  const { review, items } = data;
  const open = review.status === "OPEN";
  const shown = show === "WAITING" ? items.filter((item) => !item.decision) : items;
  const decide = (item: AccessReviewItem, decision: string, note?: string) =>
    api.post(`${SECURITY}/access-reviews/items/${item.id}/decision`, { decision, note: note ?? null });
  return (
    <div className="space-y-6">
      <PageHeader title={review.name} subtitle={`${review.number} · started by ${review.startedBy}, ${salesTime(review.startedAt)}`}>
        <StatusBadge status={review.status} />
        {manages && open && (
          <Button
            disabled={review.decided < review.items}
            onClick={() =>
              attempt(async () => {
                await api.post(`${path}/close`, {});
                await refresh();
              })
            }
          >
            Close the review
          </Button>
        )}
      </PageHeader>
      <Section title="Progress">
        <Details
          items={[
            ["Decided", `${review.decided} of ${review.items} (${progress(review.decided, review.items)}%)`],
            ["Revoked", String(review.revoked)],
            ["Due", review.dueOn ? formatCalendarDay(review.dueOn) : "No date"],
            ["Closed", review.closedAt ? salesTime(review.closedAt) : "Not yet"],
          ]}
        />
        <p className="mt-3 text-xs text-muted-foreground">
          Nobody decides their own access. Revoking needs your password again, and only someone who holds every permission of a role can revoke it.
        </p>
        {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
      </Section>
      <Section title="Roles held">
        <Tabs label="Which lines" tabs={[["WAITING", "Waiting"], ["ALL", "All"]]} value={show} onChange={setShow} />
        {shown.length === 0 ? (
          <p className="text-sm text-muted-foreground">Nothing waiting.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Person</TableHead>
                  <TableHead>Role</TableHead>
                  <TableHead>Held since</TableHead>
                  <TableHead>Decision</TableHead>
                  <TableHead />
                </TableRow>
              </TableHeader>
              <TableBody>
                {shown.map((item) => (
                  <TableRow key={item.id}>
                    <TableCell className="font-medium">
                      {item.employeeName}
                      {item.department && <span className="block text-xs text-muted-foreground">{item.department}</span>}
                    </TableCell>
                    <TableCell>{item.roleName}</TableCell>
                    <TableCell>{item.grantedAt ? salesTime(item.grantedAt) : "—"}</TableCell>
                    <TableCell>
                      {item.decision ? (
                        <>
                          <StatusBadge status={item.decision === "REVOKE" ? "REVOKED" : "KEPT"} label={item.decision === "REVOKE" ? "Revoked" : "Kept"} />
                          <span className="block text-xs text-muted-foreground">
                            {item.decidedBy}{item.note ? `: ${item.note}` : ""}
                          </span>
                        </>
                      ) : (
                        "Waiting"
                      )}
                    </TableCell>
                    <TableCell className="text-right">
                      {item.decidable && (
                        <div className="flex justify-end gap-2">
                          <Button
                            size="sm"
                            variant="outline"
                            aria-label={`Keep ${item.roleName} for ${item.employeeName}`}
                            onClick={() =>
                              attempt(async () => {
                                await decide(item, "KEEP");
                                await refresh();
                              })
                            }
                          >
                            Keep
                          </Button>
                          {item.revocable && (
                            <Button size="sm" variant="destructive" aria-label={`Revoke ${item.roleName} from ${item.employeeName}`} onClick={() => setRevoking(item)}>
                              Revoke
                            </Button>
                          )}
                        </div>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      {revoking && (
        <RecordDialog
          title={`Revoke ${revoking.roleName} from ${revoking.employeeName}`}
          fields={[{ name: "note", label: "Why it is no longer needed", type: "textarea", required: true }]}
          onClose={() => setRevoking(null)}
          onSubmit={async (values) => {
            await decide(revoking, "REVOKE", String(values.note));
            await refresh();
          }}
        />
      )}
    </div>
  );
}
