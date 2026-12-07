export const SCORES = [1, 2, 3, 4, 5] as const;

export const SCORE_LABEL: Record<number, string> = {
  1: "Very poor",
  2: "Poor",
  3: "Fair",
  4: "Good",
  5: "Very good",
};

/** "4 of 5, Good". */
export function scoreText(score: number): string {
  return `${score} of 5, ${SCORE_LABEL[score]}`;
}

/** Red for 1–2, plain for 3, filled for 4–5: a satisfied customer is a 4 or a 5. */
export function scoreBadge(score: number): string {
  return score <= 2 ? "CRITICAL" : score === 3 ? "WATCH" : "PASS";
}
