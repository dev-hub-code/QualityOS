export interface AuditFilters {
  actor: string;
  action: string;
  entityType: string;
  entityId: string;
  departmentId: string;
  from: string;
  to: string;
}

export const NO_FILTERS: AuditFilters = {
  actor: "",
  action: "",
  entityType: "",
  entityId: "",
  departmentId: "",
  from: "",
  to: "",
};

const LABELS: Record<keyof AuditFilters, string> = {
  actor: "who",
  action: "action",
  entityType: "record type",
  entityId: "record",
  departmentId: "department",
  from: "from",
  to: "to",
};

/** Only the filters that are set, trimmed, as the API takes them. */
export function setFilters(filters: AuditFilters): Partial<AuditFilters> {
  return Object.fromEntries(
    Object.entries(filters)
      .map(([name, value]) => [name, value.trim()])
      .filter(([, value]) => value),
  );
}

/** The query string for a page of the log. */
export function auditQuery(filters: AuditFilters, page: number, size: number) {
  return new URLSearchParams({
    ...setFilters(filters),
    page: String(page),
    size: String(size),
  }).toString();
}

/** What an export was narrowed by, in words: "everything" when nothing was. */
export function describeFilters(
  filters: Partial<Record<keyof AuditFilters, string>>,
  departmentName = (id: string) => id,
) {
  const parts = (Object.keys(LABELS) as (keyof AuditFilters)[])
    .filter((name) => filters[name])
    .map(
      (name) =>
        `${LABELS[name]} ${name === "departmentId" ? departmentName(filters[name]!) : filters[name]}`,
    );
  return parts.length === 0 ? "everything" : parts.join(", ");
}
