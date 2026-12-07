"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { percentOff, promotionTerms } from "@/lib/promotions";
import type { BillingCycle, Plan, PromotionOffer } from "@/lib/types";

/** Whether an offer applies to a plan on a billing period. */
export const offerFits = (offer: PromotionOffer | null, planId: string, cycle: BillingCycle) =>
  offer !== null && (offer.planIds === null || offer.planIds.includes(planId)) && (offer.cycles === null || offer.cycles.includes(cycle));

/** A promotion code entered before choosing a plan. The server says what it gives, or why it cannot be used. */
export function PromotionCode({ plans, offer, onOffer }: { plans: Plan[]; offer: PromotionOffer | null; onOffer: (offer: PromotionOffer | null) => void }) {
  const [code, setCode] = useState("");
  const [problem, setProblem] = useState("");
  const [checking, setChecking] = useState(false);
  const apply = async () => {
    setProblem("");
    setChecking(true);
    try {
      onOffer(await api.get<PromotionOffer>(`/subscription/promotions/${encodeURIComponent(code.trim())}`));
    } catch (error) {
      onOffer(null);
      setProblem((error as Error).message);
    } finally {
      setChecking(false);
    }
  };
  if (offer) {
    const planNames = offer.planIds?.map((id) => plans.find((plan) => plan.id === id)?.name ?? "another").filter(Boolean) ?? null;
    return (
      <div className="mb-4 flex flex-wrap items-center gap-3 rounded-xl border border-primary/30 bg-primary/5 p-3 text-sm" role="status">
        <span>
          <strong>{offer.code}</strong>: {percentOff(offer.percent)}. {promotionTerms({ planNames, cycles: offer.cycles, endsOn: offer.endsOn })}.
        </span>
        <Button size="sm" variant="ghost" onClick={() => { onOffer(null); setCode(""); }}>Remove</Button>
      </div>
    );
  }
  return (
    <form
      className="mb-4 flex flex-wrap items-end gap-2"
      onSubmit={(event) => {
        event.preventDefault();
        if (code.trim()) void apply();
      }}
    >
      <div className="space-y-1.5">
        <Label htmlFor="promotion-code">Promotion code</Label>
        <Input id="promotion-code" className="w-48 uppercase" value={code} onChange={(event) => setCode(event.target.value)} />
      </div>
      <Button type="submit" size="sm" variant="outline" disabled={checking || !code.trim()}>Apply</Button>
      {problem && <p role="alert" className="w-full text-sm text-destructive">{problem}</p>}
    </form>
  );
}
