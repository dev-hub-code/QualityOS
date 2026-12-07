import { activeNavHref, CONTROL_CENTER_NAV, NAV_ITEMS, type NavItem } from "./navigation";

export interface Crumb {
  label: string;
  /** Left out for the page you are on, a menu group, and a page the user may not open. */
  href?: string;
}

/** Pages within the workspace that the menu does not list. */
const UNLISTED: Record<string, string> = {
  "/notifications": "Notifications",
  "/platform/inbox": "My notifications",
  "/platform/my-file": "My personal file",
  "/search": "Search",
};

/** Fixed words in an address. Anything else beneath a menu item is a record. */
const WORDS: Record<string, string> = {
  new: "New",
  edit: "Edit",
  receive: "Receive material",
  report: "Report",
  recall: "Recall",
  exports: "Exports",
  opportunities: "Deals",
  proposals: "Proposals",
  candidates: "Candidates",
  help: "Help articles",
};

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

function decode(segment: string) {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

/**
 * The trail to a page: the area, the menu group, the menu item, then the record and what is being done with it. It
 * follows the menu, so the two always agree. Empty on an area's own first page.
 *
 * @param openable the items this user may open; the others are named without a link
 * @param titleOf  a page's heading, once it has been shown
 * @param home     where the area starts; undefined when the user has no first page there
 */
export function breadcrumbs(
  pathname: string,
  openable: readonly NavItem[],
  titleOf: (path: string) => string | undefined,
  home: string | undefined,
): Crumb[] {
  const controlCenter = pathname === "/platform" || pathname.startsWith("/platform/");
  const items = controlCenter ? CONTROL_CENTER_NAV.flatMap((section) => section.items) : NAV_ITEMS;
  if (pathname === home || pathname === "/platform") return [];

  const href = activeNavHref(pathname, items);
  const unlisted = UNLISTED[pathname];
  if (!href && !unlisted) return [];

  const trail: Crumb[] = [];
  if (home) trail.push({ label: controlCenter ? "Control Center" : "Home", href: home });
  if (!href) return [...trail, { label: unlisted }];

  const item = items.find((candidate) => candidate.href === href)!;
  const group = controlCenter
    ? CONTROL_CENTER_NAV.find((section) => section.items.includes(item))?.heading
    : item.group;
  // A group holding an item of its own name would only say it twice.
  if (group && group !== item.label) trail.push({ label: group });
  trail.push({ label: item.label, href: openable.some((other) => other.href === href) ? href : undefined });

  let path = href;
  for (const segment of pathname.slice(href.length).split("/").filter(Boolean)) {
    path += `/${segment}`;
    const label = WORDS[segment] ?? titleOf(path) ?? (UUID.test(segment) ? "Details" : decode(segment));
    trail.push({ label, href: path });
  }
  trail[trail.length - 1] = { label: trail[trail.length - 1].label };
  return trail;
}
