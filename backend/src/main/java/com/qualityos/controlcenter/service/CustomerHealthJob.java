package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Works out each paying organisation's health once a day, and tells customer managers of those newly at risk. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class CustomerHealthJob {

    private static final Duration LEASE = Duration.ofMinutes(30);

    private final CustomerHealthService health;
    private final JobRunner jobs;
    private final Duration interval;

    CustomerHealthJob(CustomerHealthService health, JobRunner jobs,
            @Value("${qualityos.jobs.customer-health.interval}") Duration interval) {
        this.health = health;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.customer-health.initial-delay}",
            fixedDelayString = "${qualityos.jobs.customer-health.interval}")
    void assess() {
        jobs.run("customer-health", LEASE, interval, context -> context.processed(health.assess()));
    }
}
