"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { useState } from "react";
import { formatMoney } from "@/components/billing/subscription-banner";
import { PROMOTIONS, termsFields, termsRecord, termsRequest, usePromotionPlans } from "@/components/platform/promotion-parts";
import { salesTime, useFailure } from "@/components/platform/sales-parts";
import { Details, PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { percentOff, PROMOTION_STATUS_LABEL, promotionTerms, usesLabel } from "@/lib/promotions";
import type { PromotionDetail } from "@/lib/types";

type Dialog = "edit" | "return" | "end";

const INVOICE_STATUS: Record<string, string> = { ISSUED: "Not paid yet", PAID: "Paid", VOID: "Replaced" };

export default function PromotionPage() {
  const { promotionId } = useParams<{ promotionId: string }>();
  const refresh = useRefresh();
  const writes = usePermission("CC_PROMOTION_MANAGE");
  const approves = usePermission("PLATFORM_BILLING_MANAGE");
  const plans = usePromotionPlans();
  const { failure, attempt } = useFailure();
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const path = `${PROMOTIONS}/${promotionId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PromotionDetail>(path) });
  if (!data) return <QueryState error={error} />;
  const { promotion, redemptions } = data;
  const post = (step: string, body: object) =>
    attempt(async () => {
      await api.post(`${path}/${step}`, { version: promotion.version, ...body });
      await refresh();
    });
  const live = promotion.status === "LIVE" || promotion.status === "PAUSED";
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={promotion.code} subtitle={`${promotion.number} · ${percentOff(promotion.percent)} · ${promotion.description}`}>
        <StatusBadge status={promotion.status} label={PROMOTION_STATUS_LABEL[promotion.status]} />
        {writes && promotion.status === "DRAFT" && <Button variant="outline" onClick={() => setDialog("edit")}>Change</Button>}
        {writes && promotion.status === "DRAFT" && <Button onClick={() => post("submit", {})}>Ask to go live</Button>}
        {approves && promotion.status === "IN_REVIEW" && !promotion.mine && (
          <>
            <Button onClick={() => post("decision", { decision: "APPROVE" })}>Make live</Button>
            <Button variant="outline" onClick={() => setDialog("return")}>Return</Button>
          </>
        )}
        {(writes || approves) && promotion.status === "LIVE" && (
          <Button variant="outline" onClick={() => post("state", { action: "PAUSE" })}>Pause</Button>
        )}
        {(writes || approves) && promotion.status === "PAUSED" && (
          <Button variant="outline" onClick={() => post("state", { action: "RESUME" })}>Resume</Button>
        )}
        {(writes || approves) && promotion.status !== "ENDED" && (
          <Button variant="ghost" onClick={() => setDialog("end")}>{live ? "End" : "Withdraw"}</Button>
        )}
      </PageHeader>
      {failure && <p role="alert" className="text-sm text-destructive">{failure}</p>}
      {promotion.status === "IN_REVIEW" && promotion.mine && (
        <p className="text-sm text-muted-foreground">Someone else in billing makes it live: you wrote or changed it.</p>
      )}
      <Section title="Terms">
        <Details
          items={[
            ["Takes off", percentOff(promotion.percent)],
            ["Applies", promotionTerms(promotion)],
            ["Usable from", formatCalendarDay(promotion.startsOn)],
            ["Uses", usesLabel(promotion.uses, promotion.maxUses)],
            ["Given on paid invoices", `${formatMoney(promotion.discountGiven)} on ${promotion.paidUses}`],
            ["Written by", promotion.editedBy === promotion.createdBy ? promotion.createdBy : `${promotion.createdBy}, changed by ${promotion.editedBy}`],
            ...(promotion.decidedBy
              ? [[live || promotion.endedAt ? "Decided by" : "Returned by", `${promotion.decidedBy}, ${salesTime(promotion.decidedAt!)}`] as [string, string]]
              : []),
            ...(promotion.decisionNote ? [["Note", promotion.decisionNote] as [string, string]] : []),
            ...(promotion.endedAt ? [["Ended", `${promotion.endedBy}, ${salesTime(promotion.endedAt)}: ${promotion.endedNote}`] as [string, string]] : []),
          ]}
        />
      </Section>
      <Section title="Used on">
        {redemptions.length === 0 ? (
          <p className="text-sm text-muted-foreground">Not used yet.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table aria-label="Invoices it was used on">
              <TableHeader>
                <TableRow>
                  <TableHead>Organisation</TableHead>
                  <TableHead>Invoice</TableHead>
                  <TableHead>Plan</TableHead>
                  <TableHead className="text-right">Took off</TableHead>
                  <TableHead>Invoice</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {redemptions.map((use) => (
                  <TableRow key={use.id}>
                    <TableCell>{use.organisation}</TableCell>
                    <TableCell>{use.invoiceNumber}</TableCell>
                    <TableCell>{use.planName}</TableCell>
                    <TableCell className="text-right">{formatMoney(use.discount)} of {formatMoney(use.listPrice)}</TableCell>
                    <TableCell>{INVOICE_STATUS[use.invoiceStatus]}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>

      {dialog === "edit" && (
        <RecordDialog
          title={`Change ${promotion.code}`}
          fields={termsFields(plans)}
          record={termsRecord(promotion)}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(path, { ...termsRequest(values), version: promotion.version });
            await refresh();
          }}
        />
      )}
      {dialog === "return" && (
        <RecordDialog
          title={`Return ${promotion.code}`}
          fields={[{ name: "note", label: "What needs changing", type: "textarea", required: true }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/decision`, { version: promotion.version, decision: "RETURN", note: values.note });
            await refresh();
          }}
        />
      )}
      {dialog === "end" && (
        <RecordDialog
          title={`${live ? "End" : "Withdraw"} ${promotion.code}`}
          fields={[{ name: "note", label: "Why", type: "textarea", required: true }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/state`, { version: promotion.version, action: "END", note: values.note });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
