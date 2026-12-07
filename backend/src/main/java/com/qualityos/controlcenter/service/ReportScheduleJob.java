package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every quarter of an hour, runs the report schedules that are due, each as its subscriber, and pauses those that can no
 * longer run for them.
 */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class ReportScheduleJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final DatasetService analytics;
    private final JobRunner jobs;
    private final Duration interval;

    ReportScheduleJob(DatasetService analytics, JobRunner jobs,
            @Value("${qualityos.jobs.report-schedules.interval}") Duration interval) {
        this.analytics = analytics;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.report-schedules.initial-delay}",
            fixedDelayString = "${qualityos.jobs.report-schedules.interval}")
    void run() {
        jobs.run("report-schedules", LEASE, interval, context -> context.processed(analytics.runDueSchedules()));
    }
}
