package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Warns before a privileged role's 90 days end, and takes it away once they have. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class PrivilegedRolesJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final JdbcTemplate jdbc;
    private final JobRunner jobs;
    private final Duration interval;

    PrivilegedRolesJob(JdbcTemplate jdbc, JobRunner jobs,
            @Value("${qualityos.jobs.privileged-roles.interval}") Duration interval) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.privileged-roles.initial-delay}",
            fixedDelayString = "${qualityos.jobs.privileged-roles.interval}")
    void expire() {
        jobs.run("privileged-roles", LEASE, interval, context -> context.processed(
                jdbc.queryForObject("SELECT control_center.privileged_roles_due()", Integer.class)));
    }
}
