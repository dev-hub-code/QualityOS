import { formatCalendarDay } from "@/lib/dates";

export const PROMOTION_STATUS_LABEL: Record<string, string> = {
  DRAFT: "Draft",
  IN_REVIEW: "Waiting to go live",
  LIVE: "Live",
  PAUSED: "Paused",
  ENDED: "Ended",
};

export const PROMOTION_TABS: [string, string][] = [
  ["", "All"],
  ["IN_REVIEW", "Waiting"],
  ["LIVE", "Live"],
  ["PAUSED", "Paused"],
  ["DRAFT", "Drafts"],
  ["ENDED", "Ended"],
];

const CYCLE_LABEL: Record<string, string> = { MONTHLY: "monthly", ANNUAL: "annual" };

/** "20% off", without trailing zeros. */
export const percentOff = (percent: number) => `${Number(percent)}% off`;

/** What a code is for, in a line: its plans, billing periods and last day. */
export function promotionTerms(terms: { planNames?: string[] | null; cycles: string[] | null; endsOn: string | null }): string {
  const plans = terms.planNames?.length ? `the ${terms.planNames.join(", ")} ${terms.planNames.length === 1 ? "plan" : "plans"}` : "any plan";
  const cycles = terms.cycles?.length === 1 ? `, ${CYCLE_LABEL[terms.cycles[0]]} billing` : "";
  const until = terms.endsOn ? `, until ${formatCalendarDay(terms.endsOn)}` : "";
  return `On the first invoice for ${plans}${cycles}${until}`;
}

/** How many times it was used, against its limit. */
export function usesLabel(uses: number, maxUses: number | null): string {
  return maxUses === null ? `${uses} used` : `${uses} of ${maxUses} used`;
}
