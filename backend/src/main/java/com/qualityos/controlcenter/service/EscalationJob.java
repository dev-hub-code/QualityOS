package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Escalates approvals that have waited, and tasks that are late, past their rule's hours. Each escalates once. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class EscalationJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final DecisionService decisions;
    private final JobRunner jobs;
    private final Duration interval;

    EscalationJob(DecisionService decisions, JobRunner jobs,
            @Value("${qualityos.jobs.escalations.interval}") Duration interval) {
        this.decisions = decisions;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.escalations.initial-delay}",
            fixedDelayString = "${qualityos.jobs.escalations.interval}")
    void escalate() {
        jobs.run("escalations", LEASE, interval, context -> context.processed(decisions.escalateDue()));
    }
}
