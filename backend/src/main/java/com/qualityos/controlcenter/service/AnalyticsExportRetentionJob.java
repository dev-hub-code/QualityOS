package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every day, erases analytics and audit log export files older than seven days. The record of each export stays. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class AnalyticsExportRetentionJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final DatasetService analytics;
    private final AccessService access;
    private final JobRunner jobs;
    private final Duration interval;

    AnalyticsExportRetentionJob(DatasetService analytics, AccessService access, JobRunner jobs,
            @Value("${qualityos.jobs.analytics-export-retention.interval}") Duration interval) {
        this.analytics = analytics;
        this.access = access;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.analytics-export-retention.initial-delay}",
            fixedDelayString = "${qualityos.jobs.analytics-export-retention.interval}")
    void erase() {
        jobs.run("analytics-export-retention", LEASE, interval, context -> context.processed(
                analytics.eraseDue() + access.eraseDueExports()));
    }
}
