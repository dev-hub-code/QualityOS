"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { salesTime, useFailure } from "@/components/platform/sales-parts";
import { Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { SecurityActivity, SecurityPerson } from "@/lib/types";

export const SECURITY = "/control-center/security";

export const useSecurityPeople = (enabled: boolean) =>
  useQuery({
    queryKey: [`${SECURITY}/people`],
    queryFn: () => api.get<SecurityPerson[]>(`${SECURITY}/people`),
    enabled,
  });

/** Tabs that set which records a list shows. */
export function Tabs({ label, tabs, value, onChange }: {
  label: string;
  tabs: [string, string][];
  value: string;
  onChange: (value: string) => void;
}) {
  return (
    <div role="tablist" aria-label={label} className="mb-3 flex flex-wrap gap-2">
      {tabs.map(([tab, name]) => (
        <Button key={tab} role="tab" aria-selected={value === tab} size="sm" variant={value === tab ? "default" : "outline"} onClick={() => onChange(tab)}>
          {name}
        </Button>
      ))}
    </div>
  );
}

/**
 * Who has an incident or vulnerability. Anyone in security takes one nobody has; whoever manages security gives it to
 * anyone in security, or to nobody.
 */
export function SecurityOwner({ path, ownerId, ownerName, open }: {
  path: string;
  ownerId: string | null;
  ownerName: string | null;
  open: boolean;
}) {
  const refresh = useRefresh();
  const works = usePermission("CC_SECURITY_WORK");
  const manages = usePermission("CC_SECURITY_MANAGE");
  const { data: people = [] } = useSecurityPeople(works && open);
  const { failure, attempt } = useFailure();
  const me = people.find((person) => person.me);
  const give = (owner: string | null) =>
    attempt(async () => {
      await api.put(`${path}/owner`, { ownerId: owner });
      await refresh();
    });
  return (
    <Section title="Owner">
      <p className="text-sm">{ownerName ?? "Nobody yet"}</p>
      {open && works && !manages && !ownerId && me && (
        <Button className="mt-3" size="sm" onClick={() => give(me.id)}>Take it</Button>
      )}
      {open && manages && people.length > 0 && (
        <div className="mt-3 space-y-1.5">
          <Label htmlFor="security-owner">Give it to</Label>
          <select
            id="security-owner"
            className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
            value={ownerId ?? ""}
            onChange={(event) => give(event.target.value || null)}
          >
            <option value="">Nobody</option>
            {people.map((person) => (
              <option key={person.id} value={person.id}>{person.fullName}{person.me ? " (me)" : ""}</option>
            ))}
          </select>
        </div>
      )}
      {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
    </Section>
  );
}

/** What happened to a record, oldest first, with notes for whoever may add them. */
export function Timeline({ activity, notePath }: { activity: SecurityActivity[]; notePath?: string }) {
  const refresh = useRefresh();
  const [adding, setAdding] = useState(false);
  return (
    <Section title="Timeline" action={notePath ? <Button size="sm" onClick={() => setAdding(true)}>Add note</Button> : undefined}>
      <ol aria-label="Timeline" className="space-y-3 text-sm">
        {activity.map((entry, index) => (
          <li key={index} className="border-l-2 pl-3">
            <p className="whitespace-pre-wrap">{entry.body}</p>
            <p className="text-xs text-muted-foreground">
              {entry.actor ?? "QualityOS"} · {salesTime(entry.createdAt)}
            </p>
          </li>
        ))}
      </ol>
      {adding && notePath && (
        <RecordDialog
          title="Add note"
          fields={[{ name: "body", label: "Note", type: "textarea", required: true }]}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post(notePath, values);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
