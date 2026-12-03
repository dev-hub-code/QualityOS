"use client";

import { useQuery } from "@tanstack/react-query";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { FieldDef } from "@/lib/record-form";
import type { Plan, Promotion } from "@/lib/types";

export const PROMOTIONS = "/control-center/promotions";

/** Plans to offer a code on, for whoever writes codes. */
export function usePromotionPlans() {
  const writes = usePermission("CC_PROMOTION_MANAGE");
  const { data = [] } = useQuery({
    queryKey: ["/platform/plans"],
    queryFn: () => api.get<Plan[]>("/platform/plans"),
    enabled: writes,
  });
  return data.filter((plan) => plan.active);
}

/** The code's terms as a form: one checkbox per plan and per billing period, none ticked meaning any. */
export function termsFields(plans: Plan[]): FieldDef[] {
  return [
    { name: "code", label: "Code", required: true },
    { name: "description", label: "What it is for", type: "textarea", required: true },
    { name: "percent", label: "Percentage off (up to 50)", type: "decimal", required: true },
    { name: "startsOn", label: "Usable from", type: "date", required: true },
    { name: "endsOn", label: "Last day it can be used", type: "date" },
    { name: "maxUses", label: "Uses in all (blank for no limit)", type: "decimal", whole: true },
    ...plans.map((plan): FieldDef => ({ name: `plan:${plan.id}`, label: `Only for ${plan.name}`, type: "checkbox" })),
    { name: "cycle:MONTHLY", label: "Only for monthly billing", type: "checkbox" },
    { name: "cycle:ANNUAL", label: "Only for annual billing", type: "checkbox" },
  ];
}

const ticked = (values: Record<string, unknown>, prefix: string) => {
  const chosen = Object.entries(values).filter(([name, on]) => name.startsWith(prefix) && on).map(([name]) => name.slice(prefix.length));
  return chosen.length ? chosen : null;
};

export function termsRequest(values: Record<string, unknown>) {
  const text = (name: string) => (typeof values[name] === "string" && (values[name] as string).trim() ? (values[name] as string).trim() : null);
  return {
    code: text("code")?.toUpperCase(),
    description: text("description"),
    percent: Number(values.percent),
    startsOn: text("startsOn"),
    endsOn: text("endsOn"),
    maxUses: text("maxUses") === null ? null : Number(values.maxUses),
    planIds: ticked(values, "plan:"),
    cycles: ticked(values, "cycle:"),
  };
}

export function termsRecord(promotion: Promotion) {
  return {
    code: promotion.code,
    description: promotion.description,
    percent: String(Number(promotion.percent)),
    startsOn: promotion.startsOn,
    endsOn: promotion.endsOn ?? "",
    maxUses: promotion.maxUses === null ? "" : String(promotion.maxUses),
    ...Object.fromEntries((promotion.planIds ?? []).map((id) => [`plan:${id}`, true])),
    ...Object.fromEntries((promotion.cycles ?? []).map((cycle) => [`cycle:${cycle}`, true])),
  };
}
