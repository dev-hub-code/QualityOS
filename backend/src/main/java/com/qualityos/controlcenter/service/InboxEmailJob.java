package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every minute, emails the Control Center notifications that are due. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class InboxEmailJob {

    private static final Duration LEASE = Duration.ofMinutes(5);

    private final InboxEmailService emails;
    private final JobRunner jobs;
    private final Duration interval;

    InboxEmailJob(InboxEmailService emails, JobRunner jobs,
            @Value("${qualityos.jobs.control-center-email.interval}") Duration interval) {
        this.emails = emails;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.control-center-email.initial-delay}",
            fixedDelayString = "${qualityos.jobs.control-center-email.interval}")
    void deliver() {
        jobs.run("control-center-email", LEASE, interval, context -> context.processed(emails.deliverDue()));
    }
}
