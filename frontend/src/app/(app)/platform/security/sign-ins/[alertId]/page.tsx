"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { salesTime } from "@/components/platform/sales-parts";
import { SECURITY } from "@/components/platform/security-parts";
import { SignInsTable } from "@/components/platform/sign-in-parts";
import { Details, PageHeader, QueryState, RecordLink, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { ALERT_RULE_LABEL, ALERT_STATUS_LABEL, INCIDENT_SEVERITY_OPTIONS } from "@/lib/security";
import type { SignInAlertDetail } from "@/lib/types";

type Dialog = "ACKNOWLEDGED" | "DISMISSED" | "incident" | "sign-out";

export default function SignInAlertPage() {
  const { alertId } = useParams<{ alertId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const works = usePermission("CC_SECURITY_WORK");
  const signsOut = usePermission("CC_ACCOUNT_SIGN_OUT");
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const path = `${SECURITY}/sign-in-alerts/${alertId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<SignInAlertDetail>(path) });
  if (!data) return <QueryState error={error} />;
  const { alert, account, recent } = data;
  const open = alert.status === "OPEN";
  return (
    <div className="max-w-5xl space-y-6">
      <PageHeader title={alert.detail} subtitle={`${alert.number} · ${ALERT_RULE_LABEL[alert.rule]} · ${salesTime(alert.createdAt)}`}>
        <StatusBadge status={alert.status} label={ALERT_STATUS_LABEL[alert.status]} />
        {works && open && <Button onClick={() => setDialog("ACKNOWLEDGED")}>Acknowledge</Button>}
        {works && open && <Button variant="outline" onClick={() => setDialog("DISMISSED")}>Dismiss</Button>}
        {works && open && <Button variant="outline" onClick={() => setDialog("incident")}>Make an incident</Button>}
      </PageHeader>
      <Section title="Alert">
        <Details
          items={[
            ["From", alert.address],
            ["Device", alert.device ?? "Not known"],
            ["Account", alert.email ?? "None"],
            ...(alert.decidedBy ? [["Dealt with by", `${alert.decidedBy}, ${salesTime(alert.decidedAt!)}`] as [string, string]] : []),
            ...(alert.note ? [["Note", alert.note] as [string, string]] : []),
          ]}
        />
        {alert.incidentId && (
          <p className="mt-3 text-sm">
            Made an incident: <RecordLink href={`/platform/security/incidents/${alert.incidentId}`}>{alert.incidentNumber}</RecordLink>
          </p>
        )}
      </Section>
      {account && (
        <Section
          title="Account"
          action={signsOut ? <Button size="sm" variant="outline" onClick={() => setDialog("sign-out")}>Sign out everywhere</Button> : undefined}
        >
          <Details
            items={[
              ["Email", account.email],
              ["Kind", account.operator ? "Control Center operator" : "Customer account"],
              ["Status", account.status === "ACTIVE" ? "Active" : account.status.toLowerCase().replace(/_/g, " ")],
              ["Organisations", String(account.organisations)],
              ["Authenticator", account.secondFactor ? "Set up" : "Not set up"],
              ["Last signed in", account.lastSignIn ? salesTime(account.lastSignIn) : "Not on record"],
              ["Open sessions", String(account.sessions)],
              ...(account.sessionsEndedAt ? [["Signed out everywhere", salesTime(account.sessionsEndedAt)] as [string, string]] : []),
            ]}
          />
        </Section>
      )}
      <Section title={account ? "Their recent sign-ins" : "Recent sign-ins from this address"}>
        <SignInsTable signIns={recent} label="Recent sign-ins" />
      </Section>

      {(dialog === "ACKNOWLEDGED" || dialog === "DISMISSED") && (
        <RecordDialog
          title={dialog === "ACKNOWLEDGED" ? `Acknowledge ${alert.number}` : `Dismiss ${alert.number}`}
          fields={[{
            name: "note",
            label: dialog === "DISMISSED" ? "Why it is nothing to worry about" : "Note",
            type: "textarea",
            required: dialog === "DISMISSED",
          }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/decision`, { version: alert.version, decision: dialog, note: values.note || null });
            await refresh();
          }}
        />
      )}
      {dialog === "incident" && (
        <RecordDialog
          title={`Make an incident of ${alert.number}`}
          fields={[
            { name: "severity", label: "Severity", type: "select", required: true, options: INCIDENT_SEVERITY_OPTIONS },
            { name: "note", label: "What you know so far", type: "textarea" },
          ]}
          record={{ severity: "SEV3" }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            const made = await api.post<{ incidentId: string }>(`${path}/incident`, {
              version: alert.version,
              severity: values.severity,
              note: values.note || null,
            });
            router.push(`/platform/security/incidents/${made.incidentId}`);
          }}
        />
      )}
      {dialog === "sign-out" && account && (
        <RecordDialog
          title={`Sign ${account.email} out everywhere`}
          fields={[REASON_FIELD]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${SECURITY}/accounts/${account.id}/sign-out`, { reason: values.reason });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
