package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every five minutes, records the tickets that have missed a target and tells whoever has them and support's leads. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class SlaJob {

    private static final Duration LEASE = Duration.ofMinutes(5);

    private final SupportDeskService desk;
    private final JobRunner jobs;
    private final Duration interval;

    SlaJob(SupportDeskService desk, JobRunner jobs, @Value("${qualityos.jobs.support-sla.interval}") Duration interval) {
        this.desk = desk;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.support-sla.initial-delay}",
            fixedDelayString = "${qualityos.jobs.support-sla.interval}")
    void check() {
        jobs.run("support-sla", LEASE, interval, context -> context.processed(desk.recordBreaches()));
    }
}
