export const OPERATOR_PAGE_SIZE = 25;

/** The operators list, narrowed by a name or email and a state, one page at a time. */
export function operatorListPath(
  search: string,
  state: string,
  page: number,
): string {
  const query = new URLSearchParams();
  if (search.trim()) query.set("q", search.trim());
  if (state) query.set("state", state);
  query.set("page", String(page));
  query.set("size", String(OPERATOR_PAGE_SIZE));
  return `/platform/operators?${query}`;
}

/** "26–50 of 1,309", or that nothing matches. */
export function pageSummary(
  page: number,
  shown: number,
  total: number,
): string {
  if (total === 0 || shown === 0) return "None";
  const first = page * OPERATOR_PAGE_SIZE + 1;
  return `${first}–${first + shown - 1} of ${total.toLocaleString("en-IN")}`;
}
