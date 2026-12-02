package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every day, erases candidates who were not hired once they have been kept for as long as HR allows. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class CandidateRetentionJob {

    private static final Duration LEASE = Duration.ofMinutes(30);

    private final RecruitmentService recruitment;
    private final JobRunner jobs;
    private final Duration interval;

    CandidateRetentionJob(RecruitmentService recruitment, JobRunner jobs,
            @Value("${qualityos.jobs.candidate-retention.interval}") Duration interval) {
        this.recruitment = recruitment;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.candidate-retention.initial-delay}",
            fixedDelayString = "${qualityos.jobs.candidate-retention.interval}")
    void erase() {
        jobs.run("candidate-retention", LEASE, interval, context -> context.processed(recruitment.eraseDue()));
    }
}
