package com.qualityos.subscription.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Erases organisations closed 90 days ago or more, keeping their billing records. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class OrganisationErasureJob {

    private static final Duration LEASE = Duration.ofMinutes(30);

    private final OrganisationData data;
    private final JobRunner jobs;
    private final Duration interval;

    OrganisationErasureJob(OrganisationData data, JobRunner jobs,
            @Value("${qualityos.jobs.organisation-erasure.interval}") Duration interval) {
        this.data = data;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.organisation-erasure.initial-delay}",
            fixedDelayString = "${qualityos.jobs.organisation-erasure.interval}")
    void erase() {
        jobs.run("organisation-erasure", LEASE, interval, context -> context.processed(data.eraseDue().size()));
    }
}
