"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { lookupAll, QueryState, RecordLink, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import { groupWork, WORK_KIND_LABEL, WORK_KIND_TAKER } from "@/lib/handover";
import type { EmployeeEntry, OpenWork as Work } from "@/lib/types";

const EMPLOYEES = "/control-center/employees";

/**
 * What is still with an employee, for whoever manages them, and handing each kind of it to someone else. An employee
 * leaves only once none is left.
 */
export function OpenWork({ employeeId, fullName }: { employeeId: string; fullName: string }) {
  const refresh = useRefresh();
  const path = `${EMPLOYEES}/${employeeId}/open-work`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<Work[]>(path) });
  const [handing, setHanding] = useState<Work["kind"] | null>(null);
  const { data: people } = useQuery({
    queryKey: [EMPLOYEES, "lookup"],
    queryFn: () => lookupAll<EmployeeEntry>(EMPLOYEES),
    enabled: handing !== null,
  });
  const groups = data ? groupWork(data) : [];
  return (
    <Section title="Open work">
      {!data ? (
        <QueryState error={error} />
      ) : groups.length === 0 ? (
        <p className="text-sm text-muted-foreground">Nothing open is theirs.</p>
      ) : (
        <div className="space-y-4">
          <p className="text-sm text-muted-foreground">
            Before {fullName} leaves, hand each kind of work to someone else. It is told, and each item&apos;s history says so.
          </p>
          {groups.map(({ kind, label, items }) => (
            <div key={kind} role="group" aria-label={label} className="space-y-1">
              <div className="flex items-center justify-between">
                <h3 className="text-sm font-medium">
                  {label} ({items.length})
                </h3>
                <Button size="sm" variant="outline" onClick={() => setHanding(kind)}>
                  Hand over {label.toLowerCase()}
                </Button>
              </div>
              <ul className="space-y-0.5 text-sm">
                {items.map((item) => (
                  <li key={item.id}>
                    <RecordLink href={item.link}>{item.number ?? item.title}</RecordLink>
                    {item.number && item.title && ` ${item.title}`}
                    <span className="text-xs text-muted-foreground"> since {formatDateTime(item.since)}</span>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}
      {handing && people && (
        <RecordDialog
          title={`Hand over ${WORK_KIND_LABEL[handing].toLowerCase()}`}
          fields={[
            {
              name: "toEmployeeId",
              label: WORK_KIND_TAKER[handing] ? `To (${WORK_KIND_TAKER[handing]})` : "To",
              type: "select",
              required: true,
              options: people
                .filter((person) => person.id !== employeeId && person.status !== "EXITED")
                .map((person) => ({
                  value: person.id,
                  label: person.designation ? `${person.fullName}, ${person.designation}` : person.fullName,
                })),
            },
            REASON_FIELD,
          ]}
          onClose={() => setHanding(null)}
          onSubmit={async (values) => {
            await api.post(`${EMPLOYEES}/${employeeId}/hand-over`, {
              kind: handing,
              toEmployeeId: values.toEmployeeId,
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
