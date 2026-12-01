import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import AnalyticsPage from "@/app/(app)/platform/analytics/page";
import DashboardPage from "@/app/(app)/platform/dashboard/page";
import { api } from "@/lib/api";

vi.mock("@/lib/api", async (real) => ({
  ...(await real<typeof import("@/lib/api")>()),
  api: { get: vi.fn() },
}));

const show = (page: ReactNode) =>
  render(<QueryClientProvider client={new QueryClient()}>{page}</QueryClientProvider>);

beforeEach(() => {
  vi.mocked(api.get).mockResolvedValue({
    permissions: [],
    mrr: 1, arr: 12, collected: 1180, refunded: 118, netCollected: 1062, collectionRate: 50, outstanding: 0,
    outstandingInvoices: 0, plans: [], months: [], revenueByPlan: [], revenueLost: 0, averageRevenue: null,
    newCustomers: 0, lostCustomers: 0, openingCustomers: 0, converted: 0, registered: 0, organisations: 0, active: 0,
    trials: 0, grace: 0, readOnly: 0, expired: 0,
  });
});

describe("collected money", () => {
  it("is shown gross, refunded and net on the dashboard", async () => {
    show(<DashboardPage />);
    expect((await screen.findByText("Net collected")).parentElement?.parentElement?.textContent).toContain("₹1,062.00");
    expect(screen.getByText("₹1,180.00 gross, ₹118.00 refunded")).toBeTruthy();
  });

  it("is shown gross, refunded and net in analytics", async () => {
    show(<AnalyticsPage />);
    for (const [label, value] of [
      ["Gross collected in period, with GST", "₹1,180.00"],
      ["Refunded in period, with GST", "₹118.00"],
      ["Net collected in period, with GST", "₹1,062.00"],
    ]) {
      const tile = (await screen.findByText(label)).closest("dl > *");
      expect(tile?.textContent).toContain(value);
    }
  });
});
