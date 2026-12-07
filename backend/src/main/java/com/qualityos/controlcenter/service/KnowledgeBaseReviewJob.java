package com.qualityos.controlcenter.service;

import com.qualityos.common.job.JobRunner;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every day, tells each owner once that an article of theirs is due for review. */
@Component
@ConditionalOnProperty(name = "qualityos.jobs.enabled", havingValue = "true")
class KnowledgeBaseReviewJob {

    private static final Duration LEASE = Duration.ofMinutes(10);

    private final KnowledgeBaseService knowledgeBase;
    private final JobRunner jobs;
    private final Duration interval;

    KnowledgeBaseReviewJob(KnowledgeBaseService knowledgeBase, JobRunner jobs,
            @Value("${qualityos.jobs.knowledge-base-reviews.interval}") Duration interval) {
        this.knowledgeBase = knowledgeBase;
        this.jobs = jobs;
        this.interval = interval;
    }

    @Scheduled(
            initialDelayString = "${qualityos.jobs.knowledge-base-reviews.initial-delay}",
            fixedDelayString = "${qualityos.jobs.knowledge-base-reviews.interval}")
    void remind() {
        jobs.run("knowledge-base-reviews", LEASE, interval, context -> context.processed(knowledgeBase.reviewSweep()));
    }
}
