import { usesKind } from "@/lib/manufacturing";
import type { ManufacturingModel } from "@/lib/types";
import {
  Banknote,
  Bug,
  BriefcaseBusiness,
  MessagesSquare,
  CalendarCheck,
  CalendarOff,
  ShieldAlert,
  UserCheck,
  Handshake,
  Percent,
  TicketPercent,
  UserPlus,
  BookOpen,
  Boxes,
  Shapes,
  Building,
  Building2,
  CalendarClock,
  CalendarDays,
  CalendarRange,
  Activity,
  TimerOff,
  ChartColumn,
  ChartNoAxesCombined,
  ClipboardCheck,
  ClipboardList,
  ClipboardPen,
  ClipboardX,
  CreditCard,
  Factory,
  FlaskConical,
  Cog,
  Layers,
  Route,
  FileChartColumn,
  FileCog,
  FilePen,
  Gauge,
  GitBranch,
  Hourglass,
  Hammer,
  HardHat,
  LayoutDashboard,
  ListChecks,
  ListTodo,
  Package,
  PackageCheck,
  ReceiptText,
  Repeat,
  ScanSearch,
  SearchCheck,
  Send,
  ArrowLeftRight,
  UserRound,
  ShieldCheck,
  SquareCheckBig,
  ShieldEllipsis,
  Siren,
  Stamp,
  Scale,
  Ruler,
  Tags,
  ToggleRight,
  Truck,
  Undo2,
  Users,
  Workflow,
  type LucideIcon,
  UserCog,
  ScrollText,
  Bell,
  Mail,
  Timer,
  SlidersHorizontal,
  Megaphone,
  LifeBuoy,
  Clock,
  HeartPulse,
  KeyRound,
  Database,
} from "lucide-react";

export const NAV_GROUPS = [
  "Set up",
  "Incoming material",
  "Quality",
  "Manufacturing setup",
  "Production",
  "Dispatch",
  "Traceability",
  "Compliance",
  "Insight",
  "Administration",
  "Account and help",
] as const;

export type NavGroup = (typeof NAV_GROUPS)[number];

export interface NavItem {
  label: string;
  href: string;
  icon: LucideIcon;
  /** Shown when the user holds any of these; omit for everyone. */
  anyPermission?: string[];
  /** Shown only when the user holds every one of these as well. */
  allPermissions?: string[];
  /** Items of a group sit together under its heading. Only the dashboard has none. */
  group?: NavGroup;
  /** Shown only when the organisation's manufacturing model uses this kind of definition. */
  definition?: "BOM" | "RECIPE";
  /**
   * Records beneath this page open to whoever the API lets read them, though the page itself is not theirs: a hiring
   * manager's openings, and the candidates someone interviews.
   */
  recordsOpen?: boolean;
}

/**
 * The workspace menu, in the order work flows through ProductionOS: set up, receive and inspect, deal with problems,
 * make, ship, trace, stay in control, then look back. Each group is a heading in the menu, and a group's items sit
 * together. The groups match the documentation's.
 */
export const NAV_ITEMS: NavItem[] = [
  { label: "Dashboard", href: "/dashboard", icon: LayoutDashboard },
  {
    label: "Facilities",
    href: "/facilities",
    icon: Factory,
    anyPermission: ["FACILITY_VIEW"],
    group: "Set up",
  },
  {
    label: "State holidays",
    href: "/state-holidays",
    icon: CalendarDays,
    anyPermission: ["FACILITY_VIEW"],
    group: "Set up",
  },
  {
    label: "Suppliers",
    href: "/suppliers",
    icon: Truck,
    anyPermission: ["SUPPLIER_VIEW"],
    group: "Set up",
  },
  {
    label: "Materials",
    href: "/materials",
    icon: Boxes,
    anyPermission: ["PRODUCT_VIEW"],
    group: "Set up",
  },
  {
    label: "Products",
    href: "/products",
    icon: Package,
    anyPermission: ["PRODUCT_VIEW"],
    group: "Set up",
  },
  {
    label: "Inspection templates",
    href: "/inspection-templates",
    icon: FileCog,
    anyPermission: ["TEMPLATE_VIEW"],
    group: "Set up",
  },
  {
    label: "Categories",
    href: "/categories",
    icon: Tags,
    anyPermission: ["SUPPLIER_VIEW", "PRODUCT_VIEW", "NCR_VIEW"],
    group: "Set up",
  },
  {
    label: "Units of measure",
    href: "/units",
    icon: Ruler,
    anyPermission: ["PRODUCT_VIEW"],
    group: "Set up",
  },
  {
    label: "Purchase orders",
    href: "/purchase-orders",
    icon: ClipboardList,
    anyPermission: ["PURCHASE_VIEW"],
    group: "Incoming material",
  },
  {
    label: "Receipts",
    href: "/material-receipts",
    icon: PackageCheck,
    anyPermission: ["PURCHASE_VIEW"],
    group: "Incoming material",
  },
  {
    label: "Inspections",
    href: "/inspections",
    icon: ClipboardCheck,
    anyPermission: ["INSPECTION_VIEW"],
    group: "Incoming material",
  },
  {
    label: "NCRs",
    href: "/ncrs",
    icon: ClipboardX,
    anyPermission: ["NCR_VIEW"],
    group: "Quality",
  },
  {
    label: "CAPAs",
    href: "/capas",
    icon: ListChecks,
    anyPermission: ["CAPA_VIEW"],
    group: "Quality",
  },
  {
    label: "Work centres",
    href: "/manufacturing/work-centers",
    icon: Factory,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Manufacturing setup",
  },
  {
    label: "Machines",
    href: "/manufacturing/machines",
    icon: Cog,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Manufacturing setup",
  },
  {
    label: "BOMs",
    href: "/manufacturing/boms",
    icon: Layers,
    anyPermission: ["MANUFACTURING_VIEW"],
    definition: "BOM",
    group: "Manufacturing setup",
  },
  {
    label: "Recipes",
    href: "/manufacturing/recipes",
    icon: FlaskConical,
    anyPermission: ["MANUFACTURING_VIEW"],
    definition: "RECIPE",
    group: "Manufacturing setup",
  },
  {
    label: "Routings",
    href: "/manufacturing/routings",
    icon: Route,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Manufacturing setup",
  },
  {
    label: "Quality checkpoints",
    href: "/manufacturing/quality-checkpoints",
    icon: SquareCheckBig,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Manufacturing setup",
  },
  {
    label: "Configuration",
    href: "/manufacturing/settings",
    icon: SlidersHorizontal,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Manufacturing setup",
  },
  {
    label: "Production plans",
    href: "/manufacturing/production-plans",
    icon: CalendarRange,
    anyPermission: ["WORK_ORDER_VIEW"],
    group: "Production",
  },
  {
    label: "Work orders",
    href: "/manufacturing/work-orders",
    icon: ClipboardPen,
    anyPermission: ["WORK_ORDER_VIEW"],
    group: "Production",
  },
  {
    label: "Scheduling",
    href: "/manufacturing/scheduling",
    icon: CalendarClock,
    anyPermission: ["WORK_ORDER_VIEW"],
    group: "Production",
  },
  {
    label: "Shop floor",
    href: "/manufacturing/shop-floor",
    icon: HardHat,
    anyPermission: ["PRODUCTION_EXECUTE", "PRODUCTION_SUPERVISE"],
    group: "Production",
  },
  {
    label: "Rework orders",
    href: "/manufacturing/rework-orders",
    icon: Hammer,
    anyPermission: ["WORK_ORDER_VIEW"],
    group: "Production",
  },
  {
    label: "Downtime",
    href: "/manufacturing/downtime",
    icon: TimerOff,
    anyPermission: ["MANUFACTURING_VIEW"],
    group: "Production",
  },
  {
    label: "Production batches",
    href: "/production-batches",
    icon: Workflow,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Production",
  },
  {
    label: "Stock transfers",
    href: "/stock-transfers",
    icon: ArrowLeftRight,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Production",
  },
  {
    label: "Customers",
    href: "/customers",
    icon: Building2,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Dispatch",
  },
  {
    label: "Dispatches",
    href: "/dispatches",
    icon: Send,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Dispatch",
  },
  {
    label: "Returns",
    href: "/dispatch-reversals",
    icon: Undo2,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Dispatch",
  },
  {
    label: "Traceability",
    href: "/traceability",
    icon: GitBranch,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Traceability",
  },
  {
    label: "Serial search",
    href: "/traceability/serials",
    icon: ScanSearch,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Traceability",
  },
  {
    label: "Recalls",
    href: "/recalls",
    icon: Siren,
    anyPermission: ["RECALL_VIEW"],
    group: "Traceability",
  },
  {
    label: "Corrections",
    href: "/material-corrections",
    icon: FilePen,
    anyPermission: ["TRACEABILITY_VIEW"],
    group: "Traceability",
  },
  {
    label: "Data checks",
    href: "/data-checks",
    icon: ListTodo,
    anyPermission: ["TRACEABILITY_MANAGE"],
    group: "Traceability",
  },
  {
    label: "Calibration",
    href: "/calibration",
    icon: Gauge,
    anyPermission: ["CALIBRATION_VIEW"],
    group: "Compliance",
  },
  {
    label: "Audits",
    href: "/audits",
    icon: SearchCheck,
    anyPermission: ["AUDIT_VIEW"],
    group: "Compliance",
  },
  {
    label: "Audit checklists",
    href: "/audit-checklists",
    icon: ListTodo,
    anyPermission: ["AUDIT_VIEW"],
    group: "Compliance",
  },
  {
    label: "Analytics",
    href: "/analytics",
    icon: ChartColumn,
    anyPermission: ["REPORT_VIEW"],
    group: "Insight",
  },
  {
    label: "Control charts",
    href: "/analytics/control-charts",
    icon: ChartNoAxesCombined,
    allPermissions: ["REPORT_VIEW", "INSPECTION_VIEW"],
    group: "Insight",
  },
  {
    label: "Production analytics",
    href: "/manufacturing/analytics",
    icon: Activity,
    anyPermission: ["PRODUCTION_ANALYTICS_VIEW"],
    group: "Insight",
  },
  {
    label: "Reports",
    href: "/reports",
    icon: FileChartColumn,
    anyPermission: ["REPORT_VIEW"],
    group: "Insight",
  },
  {
    label: "Users",
    href: "/users",
    icon: Users,
    anyPermission: ["USER_MANAGE"],
    group: "Administration",
  },
  {
    label: "Roles",
    href: "/roles",
    icon: ShieldCheck,
    anyPermission: ["ROLE_MANAGE", "USER_MANAGE"],
    group: "Administration",
  },
  {
    label: "Settings",
    href: "/settings/organisation",
    icon: Building2,
    group: "Administration",
  },
  {
    label: "Billing",
    href: "/settings/billing",
    icon: CreditCard,
    anyPermission: ["SUBSCRIPTION_MANAGE"],
    group: "Administration",
  },
  {
    label: "Audit log",
    href: "/audit-log",
    icon: ScrollText,
    anyPermission: ["AUDIT_LOG_VIEW"],
    group: "Administration",
  },
  {
    label: "Holiday calendar",
    href: "/holiday-calendar",
    icon: CalendarDays,
    group: "Account and help",
  },
  {
    label: "My account",
    href: "/settings",
    icon: UserRound,
    group: "Account and help",
  },
  {
    label: "Support",
    href: "/support",
    icon: LifeBuoy,
    group: "Account and help",
  },
  {
    label: "Documentation",
    href: "/docs",
    icon: BookOpen,
    group: "Account and help",
  },
  {
    label: "Control Center",
    href: "/platform",
    icon: ShieldEllipsis,
    anyPermission: ["PLATFORM_ADMIN"],
    group: "Account and help",
  },
];

/** Kept apart from the workspace. A page joins this list only once it works. */
export const CONTROL_CENTER_NAV: { heading: string; items: NavItem[] }[] = [
  {
    heading: "Overview",
    items: [
      { label: "Overview", href: "/platform/overview", icon: Gauge },
      {
        label: "Dashboard",
        href: "/platform/dashboard",
        icon: LayoutDashboard, anyPermission: ["PLATFORM_ANALYTICS_VIEW"]
      },
    ],
  },
  {
    heading: "Work",
    items: [
      { label: "My work", href: "/platform/workspace", icon: ListTodo },
      { label: "Tasks", href: "/platform/tasks", icon: ClipboardList },
      { label: "Approvals", href: "/platform/approvals", icon: Stamp },
      { label: "Escalations", href: "/platform/escalations", icon: Siren },
      { label: "My leave", href: "/platform/leave", icon: CalendarOff },
      { label: "Attendance", href: "/platform/attendance", icon: CalendarCheck },
      { label: "My interviews", href: "/platform/interviews", icon: MessagesSquare },
      { label: "Workflows", href: "/platform/workflows", icon: Workflow, anyPermission: ["CC_WORKFLOW_MANAGE"] },
      { label: "Decision rules", href: "/platform/decision-rules", icon: Scale, anyPermission: ["CC_DECISION_RULE_MANAGE"] },
    ],
  },
  {
    heading: "Customers",
    items: [
      {
        label: "Organisations",
        href: "/platform/organisations",
        icon: Building, anyPermission: ["PLATFORM_CUSTOMER_VIEW"]
      },
      { label: "Subscriptions", href: "/platform/subscriptions", icon: Repeat, anyPermission: ["PLATFORM_CUSTOMER_VIEW"] },
      {
        label: "Customer health",
        href: "/platform/customer-health",
        icon: HeartPulse,
        anyPermission: ["PLATFORM_CUSTOMER_VIEW"],
      },
      { label: "Trials", href: "/platform/trials", icon: Hourglass, anyPermission: ["PLATFORM_CUSTOMER_VIEW"] },
      { label: "Usage", href: "/platform/usage", icon: Gauge, anyPermission: ["PLATFORM_USAGE_VIEW"] },
    ],
  },
  {
    heading: "Sales",
    items: [
      { label: "Pipeline", href: "/platform/sales", icon: Handshake, anyPermission: ["CC_SALES_WORK", "CC_SALES_VIEW_ALL"] },
      { label: "Leads", href: "/platform/sales/leads", icon: UserPlus, anyPermission: ["CC_SALES_WORK", "CC_SALES_VIEW_ALL"] },
      {
        label: "Promotion codes",
        href: "/platform/promotions",
        icon: TicketPercent,
        anyPermission: ["CC_PROMOTION_MANAGE", "PLATFORM_BILLING_VIEW", "PLATFORM_BILLING_MANAGE", "CC_SALES_VIEW_ALL"],
      },
      {
        label: "Sales settings",
        href: "/platform/sales-settings",
        icon: Percent, anyPermission: ["CC_DECISION_RULE_MANAGE", "CC_SALES_WORK", "CC_SALES_VIEW_ALL", "CC_SALES_MANAGE"]
      },
    ],
  },
  {
    heading: "Billing",
    items: [
      { label: "Plans", href: "/platform/plans", icon: Tags, anyPermission: ["PLATFORM_PLAN_VIEW"] },
      { label: "Invoices", href: "/platform/invoices", icon: ReceiptText, anyPermission: ["PLATFORM_BILLING_VIEW"] },
      { label: "Payments", href: "/platform/payments", icon: Banknote, anyPermission: ["PLATFORM_BILLING_VIEW"] },
      {
        label: "Analytics",
        href: "/platform/analytics",
        icon: ChartNoAxesCombined, anyPermission: ["PLATFORM_ANALYTICS_VIEW"]
      },
    ],
  },
  {
    heading: "Data",
    items: [
      { label: "Reports", href: "/platform/reports", icon: FileChartColumn, anyPermission: ["PLATFORM_ANALYTICS_VIEW"] },
      { label: "Segments", href: "/platform/segments", icon: Shapes, anyPermission: ["PLATFORM_ANALYTICS_VIEW"] },
      {
        label: "Report schedules",
        href: "/platform/report-schedules",
        icon: CalendarClock,
        anyPermission: ["PLATFORM_ANALYTICS_VIEW"],
      },
      {
        label: "Datasets",
        href: "/platform/datasets",
        icon: Database,
        anyPermission: [
          "PLATFORM_ANALYTICS_VIEW",
          "CC_DATASET_REQUEST",
          "PLATFORM_BILLING_MANAGE",
          "PLATFORM_CUSTOMER_MANAGE",
          "CC_SLA_MANAGE",
          "CC_SALES_MANAGE",
        ],
      },
    ],
  },
  {
    heading: "Configuration",
    items: [
      { label: "Features", href: "/platform/features", icon: ToggleRight, anyPermission: ["PLATFORM_PLAN_VIEW"] },
      {
        label: "Platform settings",
        href: "/platform/settings",
        icon: SlidersHorizontal, anyPermission: ["PLATFORM_SYSTEM_VIEW"]
      },
      {
        label: "Announcements",
        href: "/platform/announcements",
        icon: Megaphone, anyPermission: ["PLATFORM_SUPPORT_VIEW"]
      },
    ],
  },
  {
    heading: "Operations",
    items: [
      { label: "Support", href: "/platform/support", icon: LifeBuoy, anyPermission: ["PLATFORM_SUPPORT_VIEW"] },
      {
        label: "Knowledge base",
        href: "/platform/knowledge-base",
        icon: BookOpen,
        anyPermission: ["PLATFORM_SUPPORT_VIEW", "PLATFORM_SUPPORT_WORK", "CC_KB_PUBLISH"],
      },
      { label: "Support settings", href: "/platform/support-settings", icon: Clock, anyPermission: ["CC_SLA_MANAGE"] },
      { label: "Notifications", href: "/platform/notifications", icon: Bell, anyPermission: ["PLATFORM_BILLING_VIEW"] },
      { label: "Email log", href: "/platform/email-logs", icon: Mail, anyPermission: ["PLATFORM_SUPPORT_VIEW"] },
      { label: "Jobs", href: "/platform/jobs", icon: Timer, anyPermission: ["PLATFORM_SYSTEM_VIEW"] },
      { label: "System health", href: "/status", icon: HeartPulse },
    ],
  },
  {
    heading: "Organization",
    items: [
      { label: "Departments", href: "/platform/departments", icon: Building, anyPermission: ["CC_ORG_VIEW", "CC_ORG_MANAGE", "CC_EMPLOYEE_VIEW", "CC_EMPLOYEE_MANAGE"] },
      { label: "Teams", href: "/platform/teams", icon: Boxes, anyPermission: ["CC_ORG_VIEW", "CC_ORG_MANAGE", "CC_EMPLOYEE_VIEW", "CC_EMPLOYEE_MANAGE"] },
      { label: "Employees", href: "/platform/employees", icon: HardHat, anyPermission: ["CC_EMPLOYEE_VIEW", "CC_EMPLOYEE_MANAGE"] },
      { label: "Hierarchy", href: "/platform/hierarchy", icon: GitBranch, anyPermission: ["CC_EMPLOYEE_VIEW", "CC_EMPLOYEE_MANAGE"] },
      {
        label: "Performance",
        href: "/platform/performance",
        icon: Gauge,
        anyPermission: ["CC_PERFORMANCE_VIEW", "CC_PERFORMANCE_OWN", "CC_PERFORMANCE_MANAGE"],
      },
      { label: "HR settings", href: "/platform/hr-settings", icon: CalendarDays, anyPermission: ["CC_LEAVE_MANAGE"] },
      {
        label: "Openings",
        href: "/platform/recruitment",
        icon: BriefcaseBusiness,
        anyPermission: ["CC_RECRUIT_WORK", "CC_RECRUIT_MANAGE", "CC_HIRING_APPROVE"],
        recordsOpen: true,
      },
    ],
  },
  {
    heading: "Security",
    items: [
      { label: "Incidents", href: "/platform/security/incidents", icon: ShieldAlert },
      {
        label: "Vulnerabilities",
        href: "/platform/security/vulnerabilities",
        icon: Bug,
        anyPermission: ["CC_SECURITY_VIEW", "CC_SECURITY_WORK", "CC_SECURITY_MANAGE"],
      },
      {
        label: "Sign-ins",
        href: "/platform/security/sign-ins",
        icon: KeyRound,
        anyPermission: ["CC_SECURITY_VIEW", "CC_SECURITY_WORK", "CC_SECURITY_MANAGE"],
      },
      {
        label: "Access reviews",
        href: "/platform/access-reviews",
        icon: UserCheck,
        anyPermission: ["CC_ACCESS_REVIEW", "CC_ACCESS_REVIEW_MANAGE"],
      },
      {
        label: "Operators",
        href: "/platform/operators",
        icon: UserCog,
        anyPermission: ["PLATFORM_AUDIT_VIEW"],
      },
      { label: "Roles", href: "/platform/roles", icon: KeyRound, anyPermission: ["CC_ROLE_VIEW"] },
      {
        label: "Audit log",
        href: "/platform/audit-logs",
        icon: ScrollText,
        anyPermission: ["PLATFORM_AUDIT_VIEW"],
      },
      {
        label: "Control Center audit",
        href: "/platform/control-center-audit",
        icon: ScrollText,
        anyPermission: ["PLATFORM_AUDIT_VIEW"],
      },
    ],
  },
];

/** My account alone: billing and organisation settings beneath it belong to a customer. */
const isAccountPage = (pathname: string) =>
  pathname === "/settings" ||
  ["/docs", "/platform"].some(
    (page) => pathname === page || pathname.startsWith(`${page}/`),
  );

/** A platform organisation has no records of its own, so its members only get what belongs to their account. */
export function workspaceNavItems(
  permissions: readonly string[],
  hasSubscription: boolean,
): NavItem[] {
  const visible = visibleNavItems(permissions);
  return hasSubscription
    ? visible
    : visible.filter(({ href }) => isAccountPage(href));
}

/** An operator of a platform organisation has no workspace, however they reached the page. */
export function leavesWorkspace(
  pathname: string,
  permissions: readonly string[],
  hasSubscription: boolean,
): boolean {
  return (
    !hasSubscription &&
    permissions.includes("PLATFORM_ADMIN") &&
    !isAccountPage(pathname)
  );
}

/** An operator's team decides which page they start on. A Control Center page, and never one they cannot open. */
export function controlCenterHome(permissions: readonly string[]): string {
  const items = CONTROL_CENTER_NAV.flatMap((section) => section.items);
  return (
    visibleNavItems(permissions, items).find(({ href }) =>
      href.startsWith("/platform/"),
    )?.href ?? "/settings"
  );
}

export function landingPage(permissions: readonly string[]): string {
  return permissions.includes("PLATFORM_ADMIN")
    ? controlCenterHome(permissions)
    : "/dashboard";
}

export function visibleNavItems(
  permissions: readonly string[],
  items = NAV_ITEMS,
): NavItem[] {
  return items.filter(
    (item) =>
      (!item.anyPermission ||
        item.anyPermission.some((p) => permissions.includes(p))) &&
      (!item.allPermissions ||
        item.allPermissions.every((p) => permissions.includes(p))),
  );
}

/**
 * The items in menu order, as runs that share a group: the dashboard on its own first, then one section per group
 * that has anything visible.
 */
export function navSections(
  items: readonly NavItem[],
): { group?: NavGroup; items: NavItem[] }[] {
  const sections: { group?: NavGroup; items: NavItem[] }[] = [];
  for (const item of items) {
    const last = sections.at(-1);
    if (last && last.group === item.group) {
      last.items.push(item);
    } else {
      sections.push({ group: item.group, items: [item] });
    }
  }
  return sections;
}

/** Drops BOMs or recipes when the organisation's manufacturing model does not use them. */
export function forManufacturingModel(
  items: NavItem[],
  model: ManufacturingModel | undefined,
): NavItem[] {
  return items.filter(
    (item) => !item.definition || usesKind(model, item.definition),
  );
}

/** The one link to highlight: the longest href that the path is, or sits under. */
/**
 * The Control Center page a user may not open at this address, if any. A convenience only: the backend refuses every
 * request on its own.
 */
export function refusedPage(pathname: string, permissions: readonly string[]): NavItem | undefined {
  const items = CONTROL_CENTER_NAV.flatMap((section) => section.items);
  const page = items.find((item) => item.href === activeNavHref(pathname, items));
  if (!page || (page.recordsOpen && pathname !== page.href)) return undefined;
  return visibleNavItems(permissions, [page]).length === 0 ? page : undefined;
}

export function activeNavHref(
  pathname: string,
  items: readonly NavItem[],
): string | undefined {
  return items
    .filter(({ href }) => pathname === href || pathname.startsWith(`${href}/`))
    .reduce<string | undefined>(
      (best, { href }) => (!best || href.length > best.length ? href : best),
      undefined,
    );
}
