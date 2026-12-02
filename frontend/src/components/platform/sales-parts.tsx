"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { QueryState, Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import { ACTIVITY_LABEL, ACTIVITY_OPTIONS, SOURCE_OPTIONS } from "@/lib/sales";
import type { OrganisationList, SalesActivity, SalesPerson } from "@/lib/types";

export const salesTime = (value: string) =>
  new Date(value).toLocaleString("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Kolkata" });

export function useFailure() {
  const [failure, setFailure] = useState("");
  const attempt = async (work: () => Promise<unknown>) => {
    setFailure("");
    try {
      await work();
    } catch (cause) {
      setFailure(cause instanceof Error ? cause.message : "Something went wrong.");
    }
  };
  return { failure, attempt };
}

export const useSalesPeople = (enabled = true) =>
  useQuery({
    queryKey: ["/control-center/sales/people"],
    queryFn: () => api.get<SalesPerson[]>("/control-center/sales/people"),
    enabled,
  });

/** Organisations to link a lead or deal to, for whoever may read customers. */
export function useOrganisationOptions() {
  const sees = usePermission("PLATFORM_CUSTOMER_VIEW");
  const { data } = useQuery({
    queryKey: ["/platform/organisations?size=100"],
    queryFn: () => api.get<OrganisationList>("/platform/organisations?size=100"),
    enabled: sees,
  });
  return (data?.items ?? []).map((row) => ({ value: row.tenantId, label: row.organizationName }));
}

/** Whether the caller may change a lead or deal owned by this person. */
export function useWorksOn(ownerId: string | undefined) {
  const works = usePermission("CC_SALES_WORK");
  const manages = usePermission("CC_SALES_MANAGE");
  const { data: people = [] } = useSalesPeople(works);
  const me = people.find((person) => person.me);
  return manages || (works && !!me && me.id === ownerId);
}

/** Who owns it, and for a Sales Manager, whom to give it to. */
export function Owner({ path, ownerId, ownerName }: { path: string; ownerId: string; ownerName: string }) {
  const refresh = useRefresh();
  const manages = usePermission("CC_SALES_MANAGE");
  const { data: people = [] } = useSalesPeople(manages);
  const { failure, attempt } = useFailure();
  return (
    <Section title="Owner">
      <p className="text-sm">{ownerName}</p>
      {manages && people.length > 0 && (
        <div className="mt-3 space-y-1.5">
          <Label htmlFor="sales-owner">Give it to</Label>
          <select
            id="sales-owner"
            className="h-9 rounded-xl border bg-white/70 px-2 text-sm"
            value={ownerId}
            onChange={(event) =>
              attempt(async () => {
                await api.put(`${path}/owner`, { ownerId: event.target.value });
                await refresh();
              })
            }
          >
            {people.map((person) => (
              <option key={person.id} value={person.id}>{person.fullName}</option>
            ))}
          </select>
        </div>
      )}
      {failure && <p role="alert" className="mt-2 text-sm text-destructive">{failure}</p>}
    </Section>
  );
}

const ACTIVITY_FIELDS: FieldDef[] = [
  { name: "kind", label: "What", type: "select", required: true, options: ACTIVITY_OPTIONS },
  { name: "body", label: "What happened", type: "textarea", required: true },
];

/** Calls, emails, meetings and notes, with every change of stage, owner and proposal beside them. */
export function Activities({ path, canWork }: { path: string; canWork: boolean }) {
  const refresh = useRefresh();
  const [adding, setAdding] = useState(false);
  const { data, error } = useQuery({ queryKey: [`${path}/activities`], queryFn: () => api.get<SalesActivity[]>(`${path}/activities`) });
  return (
    <Section title="Activity" action={canWork ? <Button size="sm" onClick={() => setAdding(true)}>Record activity</Button> : undefined}>
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">Nothing yet.</p>
      ) : (
        <ul className="space-y-2">
          {data.map((entry) => (
            <li key={entry.id} className="rounded-md border p-2 text-sm">
              <p className="text-muted-foreground">
                {ACTIVITY_LABEL[entry.kind] ?? entry.kind} · {entry.author} · {salesTime(entry.occurredAt)}
              </p>
              <p className="whitespace-pre-wrap">{entry.body}</p>
            </li>
          ))}
        </ul>
      )}
      {adding && (
        <RecordDialog
          title="Record activity"
          fields={ACTIVITY_FIELDS}
          record={{ kind: "CALL" }}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post(`${path}/activities`, values);
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

const VIEWS = [
  ["MINE", "Mine"],
  ["ALL", "Everyone's"],
] as const;

/** Mine or everyone's; an executive who sees only their own has no choice to make. */
export function ViewTabs({ view, setView }: { view: string; setView: (view: string) => void }) {
  const all = usePermission("CC_SALES_VIEW_ALL");
  if (!all) return null;
  return (
    <div role="tablist" aria-label="Whose" className="mb-3 flex flex-wrap gap-2">
      {VIEWS.map(([value, label]) => (
        <Button key={value} role="tab" aria-selected={view === value} size="sm" variant={view === value ? "default" : "outline"} onClick={() => setView(value)}>
          {label}
        </Button>
      ))}
    </div>
  );
}

export const LEAD_FIELDS: FieldDef[] = [
  { name: "company", label: "Company", required: true },
  { name: "contactName", label: "Contact" },
  { name: "email", label: "Email", type: "email" },
  { name: "phone", label: "Phone" },
  { name: "source", label: "Source", type: "select", required: true, options: SOURCE_OPTIONS },
  { name: "notes", label: "Notes", type: "textarea" },
];

export const blankToNull = (values: Record<string, unknown>) =>
  Object.fromEntries(Object.entries(values).map(([key, value]) => [key, value === "" ? null : value]));
