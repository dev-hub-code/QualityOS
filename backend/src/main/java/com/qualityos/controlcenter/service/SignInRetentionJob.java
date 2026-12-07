package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every day, erases sign-ins older than security keeps them. Alerts raised from them stay. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class SignInRetentionJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final SignInService signIns;
    private final JobRunner jobs;
    private final Duration interval;

    SignInRetentionJob(SignInService signIns, JobRunner jobs,
            @Value("${qualityos.jobs.sign-in-retention.interval}") Duration interval) {
        this.signIns = signIns;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.sign-in-retention.initial-delay}",
            fixedDelayString = "${qualityos.jobs.sign-in-retention.interval}")
    void erase() {
        jobs.run("sign-in-retention", LEASE, interval, context -> context.processed(signIns.eraseDue()));
    }
}
