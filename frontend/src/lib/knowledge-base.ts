const options = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }));

export const AUDIENCE_LABEL: Record<string, string> = {
  CUSTOMER: "For customers",
  INTERNAL: "Support only",
};
export const AUDIENCE_OPTIONS = options(AUDIENCE_LABEL);

export const ARTICLE_STATUS_LABEL: Record<string, string> = {
  PUBLISHED: "Published",
  UNPUBLISHED: "Not published yet",
  RETIRED: "Retired",
};

export const VERSION_STATUS_LABEL: Record<string, string> = {
  DRAFT: "Draft",
  IN_REVIEW: "Waiting to be published",
  PUBLISHED: "Published",
  SUPERSEDED: "Replaced",
  DISCARDED: "Thrown away",
};

export const KB_VIEWS: [string, string][] = [
  ["PUBLISHED", "Published"],
  ["WORKING", "Being written"],
  ["REVIEW", "Waiting to publish"],
  ["DUE", "Due for review"],
  ["ALL", "All"],
];

/** Where a customer reads an article in the app. */
export const helpPath = (id: string) => `/support/help/${id}`;

/** A reply to a customer pointing them at an article. */
export function articleReply(title: string, url: string): string {
  return `This article should help: ${title}\n${url}\n\nIf it does not, reply here and we will look into it.`;
}

/** Whether an article's next review is overdue on the given India day. */
export function reviewOverdue(dueOn: string | null, today: string): boolean {
  return dueOn !== null && dueOn <= today;
}
