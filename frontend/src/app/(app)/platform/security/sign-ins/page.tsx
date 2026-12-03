"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { salesTime } from "@/components/platform/sales-parts";
import { SECURITY, Tabs } from "@/components/platform/security-parts";
import { SignInsTable } from "@/components/platform/sign-in-parts";
import { PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { ALERT_RULE_LABEL, ALERT_STATUS_LABEL, SIGN_IN_FILTER_OPTIONS } from "@/lib/security";
import type { SignIn, SignInAlert, SignInSettings } from "@/lib/types";

function Alerts({ view }: { view: string }) {
  const path = `${SECURITY}/sign-in-alerts?view=${view}&size=100`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<SignInAlert>>(path), placeholderData: keepPreviousData });
  if (!data) return <QueryState error={error} />;
  if (data.items.length === 0) return <p className="text-sm text-muted-foreground">{view === "OPEN" ? "Nothing waiting." : "No alerts."}</p>;
  return (
    <div className="overflow-x-auto">
      <Table aria-label="Alerts">
        <TableHeader>
          <TableRow>
            <TableHead>Alert</TableHead>
            <TableHead>Rule</TableHead>
            <TableHead>From</TableHead>
            <TableHead>Raised</TableHead>
            <TableHead>Status</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.items.map((alert) => (
            <TableRow key={alert.id}>
              <TableCell className="max-w-96 font-medium">
                <Link href={`/platform/security/sign-ins/${alert.id}`} className="hover:underline">
                  <span className="mr-2 text-muted-foreground">{alert.number}</span>
                  {alert.detail}
                </Link>
              </TableCell>
              <TableCell>{ALERT_RULE_LABEL[alert.rule]}</TableCell>
              <TableCell className="font-mono text-xs">{alert.address}</TableCell>
              <TableCell className="whitespace-nowrap">{salesTime(alert.createdAt)}</TableCell>
              <TableCell><StatusBadge status={alert.status} label={ALERT_STATUS_LABEL[alert.status]} /></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

function SignIns() {
  const [search, setSearch] = useState("");
  const [outcome, setOutcome] = useState("");
  const params = new URLSearchParams({ size: "100", ...(search.trim() && { search: search.trim() }), ...(outcome && { outcome }) });
  const path = `${SECURITY}/sign-ins?${params}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<SignIn>>(path), placeholderData: keepPreviousData });
  return (
    <>
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <div className="space-y-1.5">
          <Label htmlFor="sign-in-search">Email or address</Label>
          <Input id="sign-in-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="sign-in-outcome">Outcome</Label>
          <select id="sign-in-outcome" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={outcome} onChange={(event) => setOutcome(event.target.value)}>
            {SIGN_IN_FILTER_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
          </select>
        </div>
      </div>
      {!data ? <QueryState error={error} /> : <SignInsTable signIns={data.items} label="Sign-ins" />}
      {data && data.totalItems > data.items.length && (
        <p className="mt-2 text-xs text-muted-foreground">The latest {data.items.length} of {data.totalItems}. Search to narrow them.</p>
      )}
    </>
  );
}

function Watching() {
  const refresh = useRefresh();
  const sets = usePermission("CC_SECURITY_POLICY_MANAGE");
  const [editing, setEditing] = useState(false);
  const path = `${SECURITY}/sign-in-settings`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SignInSettings>(path) });
  return (
    <Section title="What raises an alert" action={sets && data ? <Button size="sm" variant="outline" onClick={() => setEditing(true)}>Change</Button> : undefined}>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <ul className="list-disc space-y-1 pl-5 text-sm">
          <li>An operator signs in from an address or device they have not signed in from before.</li>
          <li>An operator signs in without an authenticator.</li>
          <li>Any account is locked after wrong passwords or codes.</li>
          <li>One address fails to sign in to {data.stuffingAccounts} or more accounts within {data.stuffingMinutes} minutes.</li>
          <li className="list-none pt-2 text-muted-foreground">Sign-ins are kept {data.retentionDays} days. Alerts stay.</li>
        </ul>
      )}
      {editing && data && (
        <RecordDialog
          title="What raises an alert"
          fields={[
            { name: "stuffingAccounts", label: "Accounts one address fails against", type: "decimal", whole: true, required: true },
            { name: "stuffingMinutes", label: "Within minutes", type: "decimal", whole: true, required: true },
            { name: "retentionDays", label: "Days to keep sign-ins", type: "decimal", whole: true, required: true },
            REASON_FIELD,
          ]}
          record={{
            stuffingAccounts: String(data.stuffingAccounts),
            stuffingMinutes: String(data.stuffingMinutes),
            retentionDays: String(data.retentionDays),
          }}
          onClose={() => setEditing(false)}
          onSubmit={async (values) => {
            await api.put(path, {
              version: data.version,
              stuffingAccounts: Number(values.stuffingAccounts),
              stuffingMinutes: Number(values.stuffingMinutes),
              retentionDays: Number(values.retentionDays),
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}

export default function SignInsPage() {
  const [view, setView] = useState("OPEN");
  return (
    <div className="space-y-6">
      <PageHeader title="Sign-ins" subtitle="Every attempt to sign in to any account, and the alerts raised from them." />
      <Section title={view === "SIGN_INS" ? "Sign-ins" : "Alerts"}>
        <Tabs label="What to show" tabs={[["OPEN", "Open alerts"], ["ALL", "All alerts"], ["SIGN_INS", "Sign-ins"]]} value={view} onChange={setView} />
        {view === "SIGN_INS" ? <SignIns /> : <Alerts view={view} />}
      </Section>
      <Watching />
    </div>
  );
}
