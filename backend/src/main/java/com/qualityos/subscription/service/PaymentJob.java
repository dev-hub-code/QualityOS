package com.qualityos.subscription.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds payments Razorpay took that we never heard of: its webhook did not arrive, and the customer closed the page.
 * Razorpay is asked about every order opened lately, and what it took is applied as a webhook would have.
 */
@lombok.extern.slf4j.Slf4j
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class PaymentJob {

    private static final Duration LEASE = Duration.ofMinutes(30);

    private final RazorpayPayments payments;
    private final JobRunner jobs;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Duration interval;

    PaymentJob(
            RazorpayPayments payments,
            JobRunner jobs,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            @Value("${qualityos.jobs.payments.interval}") Duration interval) {
        this.payments = payments;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.payments.initial-delay}",
            fixedDelayString = "${qualityos.jobs.payments.interval}")
    void reconcile() {
        jobs.run("payments", LEASE, interval, context -> {
            if (!payments.gateway().available()) {
                return;
            }
            List<UUID> tenants = tx.execute(status ->
                    jdbc.queryForList("SELECT tenants_with_unconfirmed_payments()", UUID.class));
            jobs.forEachTenant(context, tenants, tenant -> {
                for (String order : payments.unconfirmed()) {
                    // One Razorpay cannot answer for now is tried again next time; the others go on.
                    try {
                        payments.reconcile(order);
                        context.processed(1);
                    } catch (RuntimeException e) {
                        context.failed();
                        log.warn("Order {} could not be checked yet: {}", order, e.getMessage());
                    }
                }
            });
        });
    }
}
