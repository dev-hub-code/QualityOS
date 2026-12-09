package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The same figure is the same wherever it is shown: the dashboard, Analytics, and the datasets reports are built from.
 * Audit of 7 December 2026, step 4. Each test works in a year no other test writes to (2011 and 2012), so the figures
 * are exactly what it put there; the MRR test measures what its own customer adds.
 */
class AnalyticsReconciliationIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";

    private Session root() throws Exception {
        Session root = register();
        makeOperator(root, "SUPER_ADMIN");
        return root;
    }

    private Map<String, Object> figures(Session by, String page, String from, String to) throws Exception {
        return JsonPath.read(as(by, get(PLATFORM + "/" + page + "?from=" + from + "&to=" + to))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.data");
    }

    private static BigDecimal number(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }

    /** A paid invoice covering the period, as the billing service leaves one; returns its id. */
    private UUID paidInvoice(Session owner, String cycle, String listPrice, String promotionPercent, String from,
                             String until) {
        BigDecimal list = new BigDecimal(listPrice);
        BigDecimal discount = promotionPercent == null ? null
                : list.multiply(new BigDecimal(promotionPercent)).divide(BigDecimal.valueOf(100), 2,
                        java.math.RoundingMode.HALF_UP);
        BigDecimal amount = discount == null ? list : list.subtract(discount);
        BigDecimal tax = amount.multiply(new BigDecimal("0.18")).setScale(2, java.math.RoundingMode.HALF_UP);
        return asDatabaseSuperuser().queryForObject("""
                INSERT INTO subscription_invoices (id, tenant_id, subscription_id, invoice_number, plan_id, plan_name,
                    billing_cycle, amount, tax_percent, tax_amount, total, status, buyer_name, issued_on, due_on, paid_at,
                    period_starts_at, period_ends_at, list_price, promotion_code, promotion_percent, promotion_discount)
                SELECT gen_random_uuid(), s.tenant_id, s.id, 'REC-' || gen_random_uuid(), s.plan_id, p.name, ?, ?, 18, ?,
                    ? + ?, 'PAID', 'Reconciled', ?::timestamptz::date, ?::timestamptz::date, ?::timestamptz,
                    ?::timestamptz, ?::timestamptz, ?, ?, ?::numeric, ?
                FROM subscriptions s JOIN subscription_plans p ON p.id = s.plan_id WHERE s.tenant_id = ?
                RETURNING id""", UUID.class, cycle, amount, tax, amount, tax, from, from, from, from, until, list,
                promotionPercent == null ? null : "REC" + UUID.randomUUID().toString().substring(0, 8),
                promotionPercent, discount, owner.tenantId());
    }

    private void payment(Session owner, UUID invoice, String amount, String status, String at) {
        asDatabaseSuperuser().update("""
                INSERT INTO payment_transactions (id, tenant_id, invoice_id, provider, provider_reference, amount, status,
                    occurred_at)
                VALUES (gen_random_uuid(), ?, ?, 'MANUAL', 'REC-' || gen_random_uuid(), ?, ?, ?::timestamptz)""",
                owner.tenantId(), invoice, new BigDecimal(amount), status, at);
    }

    @Test
    void moneyInAMonthIsTheSameOnTheDashboardAndInTheCustomersDataset() throws Exception {
        Session root = root();
        Session owner = register();
        asDatabaseSuperuser().update("UPDATE tenants SET created_at = '2012-01-05 10:00+05:30' WHERE id = ?",
                owner.tenantId());
        UUID invoice = paidInvoice(owner, "MONTHLY", "1000.00", null, "2012-03-01 00:00+05:30",
                "2012-04-01 00:00+05:30");
        // Just after midnight on the 1st and just before midnight on the 31st, India time: both are March.
        payment(owner, invoice, "1180.00", "SUCCEEDED", "2012-03-01 00:30+05:30");
        payment(owner, invoice, "500.00", "SUCCEEDED", "2012-03-31 23:50+05:30");
        payment(owner, invoice, "70.00", "FAILED", "2012-03-15 12:00+05:30");

        Map<String, Object> march = figures(root, "dashboard", "2012-03-01", "2012-03-31");
        assertThat(number(march.get("collected"))).isEqualByComparingTo("1680.00");
        assertThat(number(figures(root, "analytics", "2012-03-01", "2012-03-31").get("collected")))
                .isEqualByComparingTo("1680.00");

        // As on a server in UTC, which is what the containers run in: the months must still be India's.
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        asDatabaseSuperuser().execute((java.sql.Connection connection) -> {
            try (var zone = connection.createStatement()) {
                zone.execute("SET timezone = 'UTC'");
            }
            try (var query = connection.prepareStatement("""
                    SELECT r ->> 'month', (r ->> 'paid')::numeric, (r ->> 'failedPayments')::int, (r ->> 'invoiced')::numeric
                    FROM control_center.ds_customers('2012-02-01', '2012-04-30') r WHERE r ->> '_org' = ?
                    ORDER BY 1""")) {
                query.setString(1, owner.tenantId().toString());
                try (var result = query.executeQuery()) {
                    while (result.next()) {
                        rows.add(Map.of("month", result.getString(1), "paid", result.getBigDecimal(2),
                                "failed", result.getInt(3), "invoiced", result.getBigDecimal(4)));
                    }
                }
            }
            return null;
        });
        assertThat(rows).extracting(row -> row.get("month")).containsExactly("2012-02", "2012-03", "2012-04");
        assertThat(rows.get(0)).containsEntry("failed", 0);
        assertThat((BigDecimal) rows.get(0).get("paid")).isEqualByComparingTo("0");
        assertThat((BigDecimal) rows.get(1).get("paid")).isEqualByComparingTo("1680.00");
        assertThat(rows.get(1)).containsEntry("failed", 1);
        assertThat((BigDecimal) rows.get(1).get("invoiced")).isEqualByComparingTo("1180.00");
    }

    @Test
    void churnCountsOnlyThosePayingWhenThePeriodBegan() throws Exception {
        Session root = root();
        Session paying = register();
        Session trial = register();
        paidInvoice(paying, "ANNUAL", "120000.00", null, "2011-01-01 00:00+05:30", "2012-01-01 00:00+05:30");
        // A trial that never paid, cancelled in June: nobody was lost.
        asDatabaseSuperuser().update("UPDATE subscriptions SET cancelled_at = '2011-06-10 12:00+05:30' WHERE tenant_id = ?",
                trial.tenantId());

        Map<String, Object> june = figures(root, "dashboard", "2011-06-01", "2011-06-30");
        assertThat(number(june.get("churnRate"))).isEqualByComparingTo("0");
        Map<String, Object> analytics = figures(root, "analytics", "2011-06-01", "2011-06-30");
        assertThat(number(analytics.get("customerChurn"))).isEqualByComparingTo("0");
        assertThat(analytics.get("openingCustomers")).isEqualTo(1);

        // The paying one cancels in June: both say all of them were lost.
        asDatabaseSuperuser().update("UPDATE subscriptions SET cancelled_at = '2011-06-20 12:00+05:30' WHERE tenant_id = ?",
                paying.tenantId());
        assertThat(number(figures(root, "dashboard", "2011-06-01", "2011-06-30").get("churnRate")))
                .isEqualByComparingTo("100");
        assertThat(number(figures(root, "analytics", "2011-06-01", "2011-06-30").get("customerChurn")))
                .isEqualByComparingTo("100");
    }

    @Test
    @SuppressWarnings("unchecked")
    void mrrIsOneFigureWhereverItIsShownAndCountsTheAgreedPrice() throws Exception {
        Session root = root();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String from = today.withDayOfMonth(1).toString();
        String to = today.toString();
        BigDecimal before = number(figures(root, "dashboard", from, to).get("mrr"));

        // An annual contract of ₹1,20,000 with 20% off its first invoice: ₹10,000 a month, the price agreed.
        Session owner = register();
        paidInvoice(owner, "ANNUAL", "120000.00", "20", "2026-01-01 00:00+05:30", "2099-01-01 00:00+05:30");

        Map<String, Object> dashboard = figures(root, "dashboard", from, to);
        Map<String, Object> analytics = figures(root, "analytics", from, to);
        BigDecimal mrr = number(dashboard.get("mrr"));
        assertThat(mrr.subtract(before)).isEqualByComparingTo("10000.00");
        assertThat(number(analytics.get("mrr"))).isEqualByComparingTo(mrr);
        assertThat(number(dashboard.get("arr"))).isEqualByComparingTo(mrr.multiply(BigDecimal.valueOf(12)));
        assertThat(number(analytics.get("arr"))).isEqualByComparingTo(mrr.multiply(BigDecimal.valueOf(12)));
        List<Map<String, Object>> byPlan = (List<Map<String, Object>>) analytics.get("revenueByPlan");
        BigDecimal planTotal = byPlan.stream().map(plan -> number(plan.get("mrr"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(planTotal).isCloseTo(mrr, within(new BigDecimal("0.01").multiply(BigDecimal.valueOf(byPlan.size()))));
        List<Map<String, Object>> months = (List<Map<String, Object>>) dashboard.get("months");
        assertThat(number(months.get(months.size() - 1).get("mrr"))).isEqualByComparingTo(mrr);
        BigDecimal average = number(analytics.get("averageRevenue"));
        BigDecimal paying = number(analytics.get("closingCustomers"));
        assertThat(average.multiply(paying)).isCloseTo(mrr, within(paying.multiply(new BigDecimal("0.01"))));
    }
}
