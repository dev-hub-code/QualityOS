"use client";

import { useQuery } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { approvalsNeeded, netPrice, rupees } from "@/lib/sales";
import type { DiscountLimit, SalesPlan, SalesProposal } from "@/lib/types";

export interface ProposalBody {
  planCode: string;
  billingPeriod: "MONTHLY" | "ANNUAL";
  listPrice: number | null;
  discountPercent: number;
  validUntil: string | null;
  notes: string | null;
}

/** A plan, its period and a discount, showing the price and who must approve it before anything is saved. */
export function ProposalDialog({
  title,
  proposal,
  onSubmit,
  onClose,
}: {
  title: string;
  proposal?: SalesProposal;
  onSubmit: (body: ProposalBody) => Promise<unknown>;
  onClose: () => void;
}) {
  const { data: plans = [] } = useQuery({
    queryKey: ["/control-center/sales/plans"],
    queryFn: () => api.get<SalesPlan[]>("/control-center/sales/plans"),
  });
  const { data: limits = [] } = useQuery({
    queryKey: ["/control-center/sales/discount-limits"],
    queryFn: () => api.get<DiscountLimit[]>("/control-center/sales/discount-limits"),
  });
  const [planCode, setPlanCode] = useState(proposal?.planCode ?? "");
  const [period, setPeriod] = useState<"MONTHLY" | "ANNUAL">(proposal?.billingPeriod ?? "ANNUAL");
  const [enteredPrice, setEnteredPrice] = useState(proposal ? String(proposal.listPrice) : "");
  const [discount, setDiscount] = useState(proposal ? String(proposal.discountPercent) : "0");
  const [validUntil, setValidUntil] = useState(proposal?.validUntil ?? "");
  const [notes, setNotes] = useState(proposal?.notes ?? "");
  const [failure, setFailure] = useState("");
  const [saving, setSaving] = useState(false);

  const plan = plans.find((candidate) => candidate.code === (planCode || plans[0]?.code));
  const planPrice = plan ? (period === "MONTHLY" ? plan.monthlyPrice : plan.annualPrice) : null;
  const price = planPrice ?? (Number(enteredPrice) || 0);
  const percent = Number(discount);
  const validDiscount = discount.trim() !== "" && Number.isFinite(percent) && percent >= 0 && percent <= 100;
  const needs = validDiscount ? approvalsNeeded(percent, limits) : [];

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!plan) return;
    if (!validDiscount) return setFailure("A discount is 0 to 100%.");
    if (price <= 0) return setFailure("This plan has no list price: enter one.");
    setSaving(true);
    setFailure("");
    try {
      await onSubmit({
        planCode: plan.code,
        billingPeriod: period,
        listPrice: planPrice === null ? price : null,
        discountPercent: percent,
        validUntil: validUntil || null,
        notes: notes.trim() || null,
      });
      onClose();
    } catch (cause) {
      setFailure(cause instanceof Error ? cause.message : "Something went wrong.");
    } finally {
      setSaving(false);
    }
  };

  const select = "h-9 w-full rounded-xl border bg-white/70 px-2 text-sm";
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
        </DialogHeader>
        <form className="space-y-4" onSubmit={submit}>
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="proposal-plan">Plan</Label>
              <select id="proposal-plan" className={select} value={plan?.code ?? ""} onChange={(event) => setPlanCode(event.target.value)}>
                {plans.map((option) => <option key={option.code} value={option.code}>{option.name}</option>)}
              </select>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="proposal-period">Billed</Label>
              <select id="proposal-period" className={select} value={period} onChange={(event) => setPeriod(event.target.value as "MONTHLY" | "ANNUAL")}>
                <option value="ANNUAL">Annually</option>
                <option value="MONTHLY">Monthly</option>
              </select>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="proposal-price">List price (₹)</Label>
              {planPrice !== null ? (
                <Input id="proposal-price" value={String(planPrice)} readOnly disabled />
              ) : (
                <Input id="proposal-price" inputMode="decimal" value={enteredPrice} onChange={(event) => setEnteredPrice(event.target.value)} />
              )}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="proposal-discount">Discount (%)</Label>
              <Input id="proposal-discount" inputMode="decimal" value={discount} onChange={(event) => setDiscount(event.target.value)} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="proposal-valid">Valid until</Label>
              <Input id="proposal-valid" type="date" value={validUntil} onChange={(event) => setValidUntil(event.target.value)} />
            </div>
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="proposal-notes">Notes</Label>
            <textarea id="proposal-notes" className="min-h-20 w-full rounded-xl border bg-white/70 px-3 py-2 text-sm" value={notes} onChange={(event) => setNotes(event.target.value)} />
          </div>
          <div className="rounded-xl border bg-muted/40 p-3 text-sm" aria-live="polite">
            <p>
              Offered at <strong>{validDiscount ? rupees(netPrice(price, percent)) : "—"}</strong>
              {period === "MONTHLY" ? " a month" : " a year"}
            </p>
            <p className="text-muted-foreground">
              {needs.length === 0 ? "No approval needed." : `Needs approval: ${needs.join(", ")}.`}
            </p>
          </div>
          {failure && <p role="alert" className="text-sm text-destructive">{failure}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={saving || !plan}>Save draft</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
