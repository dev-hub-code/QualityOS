package com.qualityos.subscription.service;

import java.util.UUID;

/**
 * What a refund, credit note or plan change answers when it waits for a second person: the approval request to look at.
 *
 * @param <T> what it answers once done at once
 */
public record Held<T>(T done, Waiting waiting) {

    public record Waiting(UUID heldActionId, UUID approvalId, String approval, String summary) {
    }

    static <T> Held<T> now(T done) {
        return new Held<>(done, null);
    }

    static <T> Held<T> waiting(Waiting waiting) {
        return new Held<>(null, waiting);
    }

    public boolean isWaiting() {
        return waiting != null;
    }
}
