package com.qualityos.subscription.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every five minutes, carries out approved refunds, credit notes, plan changes and closings that nobody is carrying
 * out: the application stopped after the approval, or before the action was done.
 */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class HeldActionJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final HeldActions held;
    private final JobRunner jobs;
    private final Duration interval;

    HeldActionJob(HeldActions held, JobRunner jobs, @Value("${qualityos.jobs.held-actions.interval}") Duration interval) {
        this.held = held;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.held-actions.initial-delay}",
            fixedDelayString = "${qualityos.jobs.held-actions.interval}")
    void run() {
        jobs.run("held-actions", LEASE, interval, context -> context.processed(held.carryOutDue()));
    }
}
