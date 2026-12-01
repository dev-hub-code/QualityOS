package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.subscription.service.SubscriptionService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** An organisation's whole life with its subscription, and what money paid once may never do twice. */
class BillingLifecycleIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/subscription";

    @Autowired
    private SubscriptionService subscriptions;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private com.qualityos.common.job.JobRunner jobs;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private Session owner;
    private Session admin;

    @BeforeEach
    void setUp() throws Exception {
        owner = register();
        admin = register();
        makeOperator(admin, "SUPER_ADMIN");
    }

    private String planId(String code) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM subscription_plans WHERE code = ?", String.class, code);
    }

    private BigDecimal monthly(String code) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT monthly_price FROM subscription_plans WHERE code = ?", BigDecimal.class, code);
    }

    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String request(String code) throws Exception {
        return body(as(owner, postJson(BASE + "/plan", Map.of("planId", planId(code), "cycle", "MONTHLY")))
                .andExpect(status().isCreated()));
    }

    private void pay(String invoice) throws Exception {
        String total = asDatabaseSuperuser().queryForObject(
                "SELECT total::text FROM subscription_invoices WHERE id = ?::uuid", String.class, invoice);
        as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices/" + invoice + "/payments",
                Map.of("reference", "NEFT-" + UUID.randomUUID(), "amount", total, "failed", false, "method", "NEFT",
                        "paidOn", LocalDate.now().toString())))
                .andExpect(status().isCreated());
    }

    /** Pays for a month of the plan, then moves that month so that {@code usedDays} of its 30 are gone. */
    private String paidFor(String code, int usedDays) throws Exception {
        String invoice = JsonPath.read(request(code), "$.data.id");
        pay(invoice);
        asDatabaseSuperuser().update("""
                UPDATE subscription_invoices SET period_starts_at = now() - make_interval(days => ?),
                    period_ends_at = now() + make_interval(days => ?) WHERE id = ?::uuid""",
                usedDays, 30 - usedDays, invoice);
        asDatabaseSuperuser().update("""
                UPDATE subscriptions s SET current_period_ends_at = i.period_ends_at
                FROM subscription_invoices i WHERE i.id = ?::uuid AND s.tenant_id = i.tenant_id""", invoice);
        return invoice;
    }

    private int as(java.util.function.IntSupplier work) {
        return TenantContext.callAs(owner.tenantId(), null, work::getAsInt);
    }

    private long daysLeft() {
        return asDatabaseSuperuser().queryForObject(
                "SELECT extract(day FROM current_period_ends_at - now())::bigint FROM subscriptions WHERE tenant_id = ?",
                Long.class, owner.tenantId());
    }

    private static BigDecimal number(String json, String field) {
        Object value = JsonPath.read(json, "$.data." + field);
        return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
    }

    private void change(String sql, Object... values) {
        asDatabaseSuperuser().update(sql, values);
    }

    private void ended(String ago) {
        change("UPDATE subscriptions SET current_period_ends_at = now() - ?::interval WHERE tenant_id = ?",
                ago, owner.tenantId());
    }

    private String state() throws Exception {
        return JsonPath.read(body(as(owner, get(BASE))), "$.data.state");
    }

    private ResultActions facility(String code) throws Exception {
        return as(owner, postJson("/api/v1/facilities", Map.of("code", code, "name", code)));
    }

    private ResultActions tryPaying(String raised) throws Exception {
        return as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices/"
                + JsonPath.read(raised, "$.data.id") + "/payments", Map.of("reference", "NEFT-" + UUID.randomUUID(),
                "amount", number(raised, "total").toPlainString(), "failed", false, "method", "NEFT",
                "paidOn", LocalDate.now().toString())));
    }

    private ResultActions refund(String invoice, String amount, boolean endAccess) throws Exception {
        return as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices/" + invoice
                + "/credit-notes", Map.of("amount", amount, "reason", "Asked to", "refundBy", "BANK",
                "reference", "UTR-" + UUID.randomUUID(), "refundedOn", LocalDate.now().toString(),
                "endAccess", endAccess)));
    }

    private String open() {
        return asDatabaseSuperuser().queryForObject("SELECT id::text FROM subscription_invoices WHERE tenant_id = ? "
                + "AND status = 'ISSUED'", String.class, owner.tenantId());
    }

    private String statusOf(String invoice) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT status FROM subscription_invoices WHERE id = ?::uuid", String.class, invoice);
    }

    private int notices(String type) {
        return asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM notifications WHERE tenant_id = ? "
                + "AND type = ?", Integer.class, owner.tenantId(), type);
    }

    /** Time goes by for a quote and everything paid before it. */
    private void daysPass(int days) {
        change("""
                UPDATE subscription_invoices SET quoted_at = quoted_at - make_interval(days => ?),
                    issued_on = issued_on - ?, due_on = due_on - ?,
                    period_starts_at = period_starts_at - make_interval(days => ?),
                    period_ends_at = period_ends_at - make_interval(days => ?) WHERE tenant_id = ?""",
                days, days, days, days, days, owner.tenantId());
        change("UPDATE subscriptions SET current_period_ends_at = current_period_ends_at - make_interval(days => ?) "
                + "WHERE tenant_id = ?", days, owner.tenantId());
    }

    @Test
    void fromTrialToPayingToLapsedAndBack() throws Exception {
        assertThat(state()).isEqualTo("TRIAL");
        paidFor("GROWTH", 25);
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(as(() -> subscriptions.raiseRenewal())).isEqualTo(1);
        pay(open());
        assertThat(daysLeft()).isBetween(32L, 37L);
        as(owner, postJson(BASE + "/cancel", Map.of())).andExpect(status().isOk());
        facility("A").andExpect(status().isCreated());
        ended("1 day");
        assertThat(state()).isEqualTo("GRACE");
        assertThat(as(() -> subscriptions.raiseRenewal())).isZero();
        ended("60 days");
        assertThat(state()).isEqualTo("READ_ONLY");
        facility("B").andExpect(status().isForbidden());
        pay(JsonPath.read(request("GROWTH"), "$.data.id"));
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(daysLeft()).isBetween(27L, 31L);
        facility("B").andExpect(status().isCreated());
    }

    // Credit for unused time

    @Test
    void whatWasPaidIsNeverCreditedTwice() throws Exception {
        paidFor("GROWTH", 0);
        String up = request("PROFESSIONAL");
        pay(JsonPath.read(up, "$.data.id"));
        BigDecimal paid = monthly("GROWTH").add(number(up, "amount"));
        assertThat(number(request("STARTER"), "prorationCredit"))
                .isBetween(paid.subtract(BigDecimal.TEN), paid.add(BigDecimal.ONE));
    }

    @Test
    void changingPlanAgainAndAgainMakesNoTime() throws Exception {
        paidFor("PROFESSIONAL", 0);
        BigDecimal paid = monthly("PROFESSIONAL");
        for (String plan : new String[] {"STARTER", "GROWTH", "STARTER", "GROWTH"}) {
            String raised = request(plan);
            assertThat(number(raised, "prorationCredit")).as(plan)
                    .isBetween(paid.subtract(new BigDecimal("400")), paid);
            assertThat((String) JsonPath.read(raised, "$.data.status")).isEqualTo("PAID");
        }
        assertThat(daysLeft()).isLessThan(55L);
    }

    @Test
    void creditUsedOnAnotherPlanCannotBeRefundedAsWell() throws Exception {
        String growth = paidFor("GROWTH", 10);
        pay(JsonPath.read(request("PROFESSIONAL"), "$.data.id"));
        BigDecimal used = monthly("GROWTH").divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
        refund(growth, used.add(BigDecimal.TEN).toPlainString(), false).andExpect(status().isUnprocessableContent());
        // What was used of it before the change can still be given back.
        refund(growth, used.subtract(BigDecimal.TEN).toPlainString(), false).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.taxAmount").value(used.subtract(BigDecimal.TEN)
                        .multiply(new BigDecimal("0.18")).setScale(2, RoundingMode.HALF_UP).doubleValue()));
    }

    @Test
    void aRefundReplacesTheUpgradeThatWasPricedWithIt() throws Exception {
        String growth = paidFor("GROWTH", 0);
        String up = request("PROFESSIONAL");
        refund(growth, monthly("GROWTH").toPlainString(), false).andExpect(status().isCreated());
        assertThat(statusOf(JsonPath.read(up, "$.data.id"))).isEqualTo("VOID");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT amount FROM subscription_invoices WHERE id = ?::uuid",
                BigDecimal.class, open())).isEqualByComparingTo(monthly("PROFESSIONAL"));
        tryPaying(up).andExpect(status().isConflict());
    }

    @Test
    void aPartRefundLowersTheCreditAndLeavesAnOrdinaryInvoiceAlone() throws Exception {
        String growth = paidFor("GROWTH", 0);
        BigDecimal half = monthly("GROWTH").divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        String renewal = request("GROWTH");
        refund(growth, half.toPlainString(), false).andExpect(status().isCreated());
        assertThat(statusOf(JsonPath.read(renewal, "$.data.id"))).isEqualTo("ISSUED");
        assertThat(number(request("PROFESSIONAL"), "prorationCredit"))
                .isBetween(half.subtract(BigDecimal.TEN), half.add(BigDecimal.ONE));
    }

    @Test
    void anUpgradeIsNotPaidAtItsOldCreditAfterItsDueDate() throws Exception {
        paidFor("GROWTH", 0);
        String up = request("PROFESSIONAL");
        daysPass(8);
        tryPaying(up).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("credit")));
        assertThat(statusOf(JsonPath.read(up, "$.data.id"))).isEqualTo("ISSUED");
        assertThat(as(() -> subscriptions.replaceIfCreditChanged() ? 1 : 0)).isEqualTo(1);
        BigDecimal left = monthly("GROWTH").multiply(BigDecimal.valueOf(22))
                .divide(BigDecimal.valueOf(30), 2, RoundingMode.DOWN);
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT proration_credit FROM subscription_invoices WHERE id = ?::uuid", BigDecimal.class, open()))
                .isBetween(left.subtract(BigDecimal.ONE), left);
        pay(open());
    }

    @Test
    void timeUsedBeforeAnUpgradeIsPaidComesOffItsPeriod() throws Exception {
        paidFor("GROWTH", 0);
        String up = request("PROFESSIONAL");
        daysPass(5);
        tryPaying(up).andExpect(status().isCreated());
        // Five of Growth's days, at what they cost, are three of Professional's.
        assertThat(daysLeft()).isBetween(26L, 28L);
        // And what it is worth to the next plan is what was bought, not what was quoted.
        BigDecimal bought = monthly("PROFESSIONAL").subtract(
                monthly("GROWTH").divide(BigDecimal.valueOf(6), 2, RoundingMode.DOWN));
        assertThat(number(request("STARTER"), "prorationCredit"))
                .isBetween(bought.subtract(BigDecimal.TEN), bought.add(BigDecimal.TEN));
    }

    @Test
    void anUpgradePaidAtOnceKeepsItsWholePeriod() throws Exception {
        paidFor("GROWTH", 0);
        tryPaying(request("PROFESSIONAL")).andExpect(status().isCreated());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT current_period_ends_at > (now() AT TIME ZONE 'UTC' "
                + "+ interval '1 month') AT TIME ZONE 'UTC' - interval '10 minutes' FROM subscriptions WHERE tenant_id = ?", Boolean.class, owner.tenantId())).isTrue();
    }

    @Test
    void accessEndedByARefundLeavesNothingToCredit() throws Exception {
        refund(paidFor("PROFESSIONAL", 0), "100", true).andExpect(status().isCreated());
        pay(JsonPath.read(request("STARTER"), "$.data.id"));
        assertThat(number(request("GROWTH"), "prorationCredit"))
                .isBetween(monthly("STARTER").subtract(BigDecimal.TEN), monthly("STARTER"));
    }

    @Test
    void accessEndedByARefundIsNotCreditedAfterBuyingTheSamePlanAgain() throws Exception {
        refund(paidFor("PROFESSIONAL", 0), "100", true).andExpect(status().isCreated());
        pay(JsonPath.read(request("PROFESSIONAL"), "$.data.id"));
        assertThat(number(request("GROWTH"), "prorationCredit"))
                .isBetween(monthly("PROFESSIONAL").subtract(BigDecimal.TEN), monthly("PROFESSIONAL"));
    }

    @Test
    void refundingAllThatIsLeftReturnsOnlyItsOwnGst() throws Exception {
        String growth = paidFor("GROWTH", 10);
        pay(JsonPath.read(request("PROFESSIONAL"), "$.data.id"));
        BigDecimal left = asDatabaseSuperuser().queryForObject("SELECT amount - credited_amount "
                + "FROM subscription_invoices WHERE id = ?::uuid", BigDecimal.class, growth);
        refund(growth, left.toPlainString(), false).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.taxAmount").value(left.multiply(new BigDecimal("0.18"))
                        .setScale(2, RoundingMode.HALF_UP).doubleValue()));
    }

    @Test
    void anInvoiceAgreedWithOurTeamCreditsTimeAlreadyPaidFor() throws Exception {
        paidFor("GROWTH", 5);
        BigDecimal left = monthly("GROWTH").multiply(BigDecimal.valueOf(25))
                .divide(BigDecimal.valueOf(30), 2, RoundingMode.DOWN);
        String raised = body(as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices",
                Map.of("planId", planId("PROFESSIONAL"), "cycle", "MONTHLY", "amount", "9000", "reason", "Agreed")))
                .andExpect(status().isCreated()));
        assertThat(number(raised, "listPrice")).isEqualByComparingTo("9000");
        assertThat(number(raised, "prorationCredit")).isBetween(left.subtract(BigDecimal.ONE), left);
        assertThat(number(raised, "amount"))
                .isEqualByComparingTo(new BigDecimal("9000").subtract(number(raised, "prorationCredit")));
    }

    @Test
    void anAgreedInvoiceCoveredByTimeAlreadyPaidForIsSettled() throws Exception {
        paidFor("PROFESSIONAL", 0);
        String raised = body(as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices",
                Map.of("planId", planId("STARTER"), "cycle", "MONTHLY", "amount", "1000", "reason", "Agreed")))
                .andExpect(status().isCreated()));
        assertThat((String) JsonPath.read(raised, "$.data.status")).isEqualTo("PAID");
    }

    private String preview(String plan, String amount) throws Exception {
        return body(as(admin, get("/api/v1/platform/organisations/" + owner.tenantId() + "/invoice-preview")
                .param("planId", planId(plan)).param("cycle", "MONTHLY").param("amount", amount)));
    }

    @Test
    void anInvoiceIsPreviewedAsItWillBeRaisedAndNothingChanges() throws Exception {
        paidFor("GROWTH", 5);
        String before = preview("PROFESSIONAL", "9000");
        assertThat(number(before, "listPrice")).isEqualByComparingTo("9000");
        assertThat(number(before, "credit")).isPositive();
        assertThat(number(before, "amount")).isEqualByComparingTo(
                new BigDecimal("9000").subtract(number(before, "credit")));
        assertThat((Object) JsonPath.read(before, "$.data.replaces")).isNull();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM subscription_invoices WHERE "
                + "tenant_id = ?", Integer.class, owner.tenantId())).isEqualTo(1);
        String raised = body(as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices",
                Map.of("planId", planId("PROFESSIONAL"), "cycle", "MONTHLY", "amount", "9000", "reason", "Agreed"))));
        assertThat(number(raised, "total")).isBetween(number(before, "total").subtract(BigDecimal.ONE),
                number(before, "total").add(BigDecimal.ONE));
        assertThat((String) JsonPath.read(preview("PROFESSIONAL", "9000"), "$.data.replaces"))
                .isEqualTo(JsonPath.read(raised, "$.data.invoiceNumber"));
        as(owner, get("/api/v1/platform/organisations/" + owner.tenantId() + "/invoice-preview")
                .param("planId", planId("GROWTH")).param("cycle", "MONTHLY")).andExpect(status().isForbidden());
        as(admin, get("/api/v1/platform/organisations/" + owner.tenantId() + "/invoice-preview")
                .param("planId", planId("GROWTH")).param("cycle", "MONTHLY").param("amount", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void whatIsLeftToCreditLeavesOutCreditNotesAndWhatWentToAnotherPlan() throws Exception {
        String growth = paidFor("GROWTH", 0);
        String path = "/api/v1/platform/organisations/" + owner.tenantId() + "/invoices/";
        refund(growth, "100", false).andExpect(status().isCreated());
        as(admin, get(path + growth + "/creditable")).andExpect(jsonPath("$.data")
                .value(monthly("GROWTH").subtract(new BigDecimal("100")).doubleValue()));
        String up = request("PROFESSIONAL");
        as(admin, get(path + JsonPath.read(up, "$.data.id") + "/creditable")).andExpect(jsonPath("$.data").value(0));
        pay(JsonPath.read(up, "$.data.id"));
        String left = body(as(admin, get(path + growth + "/creditable")));
        assertThat(new BigDecimal(JsonPath.read(left, "$.data").toString())).isLessThan(BigDecimal.TEN);
        as(owner, get(path + growth + "/creditable")).andExpect(status().isForbidden());
    }

    @Test
    void recurringRevenueIsThePriceAgreedNotWhatOneInvoiceCameTo() throws Exception {
        paidFor("GROWTH", 0);
        pay(JsonPath.read(body(as(admin, postJson("/api/v1/platform/organisations/" + owner.tenantId() + "/invoices",
                Map.of("planId", planId("PROFESSIONAL"), "cycle", "MONTHLY", "amount", "9000", "reason", "Agreed")))),
                "$.data.id"));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT monthly FROM platform_contracts_at(now()) "
                + "WHERE tenant_id = ?", BigDecimal.class, owner.tenantId())).isEqualByComparingTo("9000");
    }

    @Test
    void anInvoiceIsMadeOutToTheOrganisationWhenItsLegalNameIsBlank() throws Exception {
        String name = asDatabaseSuperuser().queryForObject("SELECT name FROM tenants WHERE id = ?", String.class,
                owner.tenantId());
        String current = body(as(owner, get("/api/v1/organizations/" + owner.tenantId())));
        Map<String, Object> form = new java.util.HashMap<>(JsonPath.<Map<String, Object>>read(current, "$.data"));
        for (String[] each : new String[][] {{"  ", name}, {" Alpha Private Limited ", "Alpha Private Limited"}}) {
            form.put("legalName", each[0]);
            form.put("version", asDatabaseSuperuser().queryForObject("SELECT version FROM tenants WHERE id = ?",
                    Long.class, owner.tenantId()));
            as(owner, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .put("/api/v1/organizations/" + owner.tenantId()).contentType("application/json")
                    .content(json.writeValueAsString(form))).andExpect(status().isOk());
            assertThat(asDatabaseSuperuser().queryForObject("SELECT legal_name FROM tenants WHERE id = ?", String.class,
                    owner.tenantId())).isEqualTo(each[0].isBlank() ? null : each[1]);
            assertThat((String) JsonPath.read(request("GROWTH"), "$.data.buyerName")).isEqualTo(each[1]);
        }
        // However it came to be blank.
        change("UPDATE tenants SET legal_name = '' WHERE id = ?", owner.tenantId());
        assertThat((String) JsonPath.read(request("GROWTH"), "$.data.buyerName")).isEqualTo(name);
    }

    // Notices, as the job sends them: with no transaction around them

    private void runNoticeJob() throws Exception {
        Class<?> type = Class.forName("com.qualityos.subscription.service.SubscriptionNoticeJob");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object job = constructor.newInstance(subscriptions, jobs, jdbc, transactions, java.time.Duration.ZERO);
        var send = type.getDeclaredMethod("send");
        send.setAccessible(true);
        send.invoke(job);
    }

    @Test
    void theJobSendsTheExpiryNotice() throws Exception {
        change("UPDATE subscriptions SET current_period_ends_at = now() + interval '12 hours' WHERE tenant_id = ?",
                owner.tenantId());
        runNoticeJob();
        assertThat(notices("SUBSCRIPTION_EXPIRY")).isPositive();
    }

    @Test
    void theJobSendsTheOverdueNoticeUnlessTheyCancelledSince() throws Exception {
        paidFor("GROWTH", 25);
        runNoticeJob();
        assertThat(notices("RENEWAL_INVOICE")).isPositive();
        change("UPDATE subscription_invoices SET issued_on = current_date - 9, due_on = current_date - 3 "
                + "WHERE id = ?::uuid", open());
        as(owner, postJson(BASE + "/cancel", Map.of())).andExpect(status().isOk());
        runNoticeJob();
        assertThat(notices("INVOICE_OVERDUE")).isZero();
        as(owner, postJson(BASE + "/resume", Map.of())).andExpect(status().isOk());
        runNoticeJob();
        assertThat(notices("INVOICE_OVERDUE")).isPositive();
    }

    @Test
    void aPlanChosenAfterCancellingIsStillFollowedUp() throws Exception {
        paidFor("GROWTH", 10);
        as(owner, postJson(BASE + "/cancel", Map.of())).andExpect(status().isOk());
        request("PROFESSIONAL");
        change("UPDATE subscription_invoices SET issued_on = current_date - 9, due_on = current_date - 3 "
                + "WHERE id = ?::uuid", open());
        assertThat(as(() -> subscriptions.sendOverdueNotice())).isEqualTo(1);
    }

    // More time, and payments

    @Test
    void moreTimeForALapsedOrganisationStartsNow() throws Exception {
        ended("60 days");
        as(() -> subscriptions.extend(14, false) == null ? 0 : 1);
        assertThat(state()).isEqualTo("TRIAL");
        assertThat(daysLeft()).isBetween(13L, 14L);
        as(() -> subscriptions.extend(7, false) == null ? 0 : 1);
        assertThat(daysLeft()).as("added to what is left").isBetween(20L, 21L);
    }

    @Test
    void twoPaymentsOfOneInvoiceAtOnceApplyOnce() throws Exception {
        String raised = request("GROWTH");
        var codes = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        Runnable payment = () -> {
            try {
                codes.add(tryPaying(raised).andReturn().getResponse().getStatus());
            } catch (Exception e) {
                codes.add(-1);
            }
        };
        Thread one = new Thread(payment);
        Thread two = new Thread(payment);
        one.start();
        two.start();
        one.join();
        two.join();
        assertThat(codes).containsExactlyInAnyOrder(201, 409);
        assertThat(daysLeft()).isBetween(27L, 31L);
    }

    @Test
    void aPaymentOnceReportedFailedCanGoThroughUnderTheSameReference() throws Exception {
        String raised = request("GROWTH");
        String path = "/api/v1/platform/organisations/" + owner.tenantId() + "/invoices/"
                + JsonPath.read(raised, "$.data.id") + "/payments";
        Map<String, Object> payment = new java.util.HashMap<>(Map.of("reference", "UTR-" + UUID.randomUUID(),
                "amount", number(raised, "total").toPlainString(), "failed", true, "failureReason", "Bank down",
                "method", "NEFT", "paidOn", LocalDate.now().toString()));
        as(admin, postJson(path, payment)).andExpect(status().isCreated());
        as(admin, postJson(path, payment)).andExpect(jsonPath("$.data.status").value("FAILED"));
        assertThat(state()).isEqualTo("TRIAL");
        payment.put("failed", false);
        payment.put("amount", "1");
        as(admin, postJson(path, payment)).andExpect(status().isUnprocessableContent());
        payment.put("amount", number(raised, "total").toPlainString());
        as(admin, postJson(path, payment)).andExpect(jsonPath("$.data.status").value("SUCCEEDED"));
        assertThat(state()).isEqualTo("ACTIVE");
        // Told again that it went through, nothing is paid twice.
        as(admin, postJson(path, payment)).andExpect(jsonPath("$.data.status").value("SUCCEEDED"));
        // Told of the failure again, nothing is taken back.
        payment.put("failed", true);
        as(admin, postJson(path, payment)).andExpect(jsonPath("$.data.status").value("SUCCEEDED"));
        assertThat(state()).isEqualTo("ACTIVE");
    }
}
