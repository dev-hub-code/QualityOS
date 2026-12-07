"use client";

import { useQuery } from "@tanstack/react-query";
import {
  Boxes,
  Building,
  Building2,
  CircleAlert,
  CircleCheck,
  FileText,
  Hourglass,
  KeyRound,
  LifeBuoy,
  Lock,
  Mail,
  ScrollText,
  ShieldAlert,
  UserCog,
  UserMinus,
  UserPlus,
  Users,
  type LucideIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import { RankBars } from "@/components/analytics/charts";
import { DashboardFrame, HeroHeading, Panel, Pending } from "@/components/app/showcase";
import { formatMoney } from "@/components/billing/subscription-banner";
import { QueryState } from "@/components/records/parts";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { CONTROL_CENTER_NAV, visibleNavItems } from "@/lib/navigation";
import type { ControlCenterOverview } from "@/lib/types";

type Figure = [icon: LucideIcon, label: string, value: ReactNode, href?: string];

/** One part of the page, as a panel of counts that link to where the work is. */
function Part({ title, figures }: { title: string; figures: Figure[] }) {
  return (
    <Panel title={title}>
      <div className="grid gap-3 sm:grid-cols-2">
        {figures.map(([icon, label, value, href]) => (
          <Pending key={label} icon={icon} label={label} value={value} href={href} />
        ))}
      </div>
    </Panel>
  );
}

export default function ControlCenterOverviewPage() {
  const { data: me } = useMe();
  const open = visibleNavItems(me?.permissions ?? [], CONTROL_CENTER_NAV.flatMap(({ items }) => items));
  /** The address when this reader may open it. The figure shows either way. */
  const link = (href: string) => (open.some((item) => item.href === href) ? href : undefined);
  const { data, error } = useQuery({
    queryKey: ["/control-center/dashboard"],
    queryFn: () => api.get<ControlCenterOverview>("/control-center/dashboard"),
  });
  const parts = data && Object.values(data).some((part) => part !== null);
  return (
    <DashboardFrame>
      <HeroHeading badge="Control Center" lead="Overview">
        <p className="max-w-2xl text-base text-slate-600 sm:text-lg">
          Counted from records now. Each part is here only if your roles let you read what it counts.
        </p>
      </HeroHeading>
      {!data ? (
        <div className="mt-6">
          <QueryState error={error} />
        </div>
      ) : !parts ? (
        <p className="mt-8 text-sm text-slate-600">
          Your roles do not include anything this page counts yet. Ask whoever manages operators if you need more.
        </p>
      ) : (
        <div className="mt-8 grid gap-6 xl:grid-cols-2">
          {data.customers && (
            <Part
              title="Customers"
              figures={[
                [Building2, "Organisations", data.customers.organisations, link("/platform/organisations")],
                [CircleCheck, "Active", data.customers.active, link("/platform/subscriptions")],
                [Hourglass, "On trial", data.customers.trials, link("/platform/trials")],
                [CircleAlert, "In grace period", data.customers.grace, link("/platform/subscriptions")],
                [Lock, "Read-only", data.customers.readOnly, link("/platform/subscriptions")],
              ]}
            />
          )}
          {data.billing && (
            <Part
              title="Billing"
              figures={[
                [FileText, "Unpaid invoices", data.billing.unpaidInvoices, link("/platform/invoices")],
                [FileText, "Unpaid", formatMoney(data.billing.unpaid), link("/platform/invoices")],
                [CircleAlert, "Overdue invoices", data.billing.overdueInvoices, link("/platform/invoices")],
              ]}
            />
          )}
          {data.support && (
            <Part
              title="Support"
              figures={[
                [LifeBuoy, "Open tickets", data.support.open, link("/platform/support")],
                [LifeBuoy, "In progress", data.support.inProgress, link("/platform/support")],
                [Mail, "Waiting for the customer", data.support.waitingForCustomer, link("/platform/support")],
              ]}
            />
          )}
          {data.people && (
            <Panel title="People">
              <div className="grid gap-3 sm:grid-cols-2">
                {(
                  [
                    [Users, "Employees", data.people.employees, link("/platform/employees")],
                    [UserPlus, "Joined this month", data.people.joinedThisMonth],
                    [UserMinus, "Left this month", data.people.leftThisMonth],
                    [Hourglass, "On probation", data.people.onProbation],
                    [CircleAlert, "On leave", data.people.onLeave],
                    [CircleAlert, "Serving notice", data.people.onNotice],
                    [Building, "In no department", data.people.unplaced, link("/platform/employees")],
                  ] as Figure[]
                ).map(([icon, label, value, href]) => (
                  <Pending key={label} icon={icon} label={label} value={value} href={href} />
                ))}
              </div>
              {data.people.departments.length > 0 && (
                <div className="mt-5">
                  <RankBars
                    headings={["Department", "Employees"]}
                    rows={data.people.departments.map((department) => ({
                      label: department.name,
                      value: department.count,
                      display: String(department.count),
                    }))}
                  />
                </div>
              )}
            </Panel>
          )}
          {data.organisation && (
            <Part
              title="Organisation"
              figures={[
                [Building, "Departments", data.organisation.departments, link("/platform/departments")],
                [CircleAlert, "Departments with no head", data.organisation.departmentsWithoutHead, link("/platform/departments")],
                [Boxes, "Teams", data.organisation.teams, link("/platform/teams")],
                [CircleAlert, "Teams with no lead", data.organisation.teamsWithoutLead, link("/platform/teams")],
              ]}
            />
          )}
          {data.access && (
            <Part
              title="Access"
              figures={[
                [KeyRound, "Active roles", data.access.roles, link("/platform/roles")],
                [KeyRound, "Roles nobody holds", data.access.unusedRoles, link("/platform/roles")],
                [Lock, "Inactive roles", data.access.inactiveRoles, link("/platform/roles")],
                [ScrollText, "Permissions", data.access.permissions, link("/platform/roles")],
              ]}
            />
          )}
          {data.security && (
            <Part
              title="Security"
              figures={[
                [UserCog, "Operators", data.security.operators, link("/platform/operators")],
                [ShieldAlert, "Without an authenticator", data.security.withoutAuthenticator, link("/platform/operators")],
                [Mail, "Open invitations", data.security.openInvitations, link("/platform/operators")],
                [ScrollText, "Changes in the last 7 days", data.security.changesThisWeek, link("/platform/audit-logs")],
              ]}
            />
          )}
        </div>
      )}
    </DashboardFrame>
  );
}
