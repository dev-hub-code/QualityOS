package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Records each complete month's department performance once, early in the next month. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class PerformanceJob {

    private static final Duration LEASE = Duration.ofMinutes(30);

    private final PerformanceService performance;
    private final JobRunner jobs;
    private final Duration interval;

    PerformanceJob(PerformanceService performance, JobRunner jobs,
            @Value("${qualityos.jobs.performance-figures.interval}") Duration interval) {
        this.performance = performance;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.performance-figures.initial-delay}",
            fixedDelayString = "${qualityos.jobs.performance-figures.interval}")
    void record() {
        jobs.run("performance-figures", LEASE, interval, context -> context.processed(performance.recordDue()));
    }
}
