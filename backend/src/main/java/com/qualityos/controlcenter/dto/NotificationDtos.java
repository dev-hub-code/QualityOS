package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

/** An operator's own notifications, and whether each type also comes by email. */
public final class NotificationDtos {

    private NotificationDtos() {
    }

    public record Notification(UUID id, String type, String title, String body, String link, Instant createdAt,
            boolean read) {
    }

    public record Unread(long count) {
    }

    public record Preference(String type, String name, String description, boolean emailEnabled) {
    }

    public record PreferenceRequest(@NotNull Boolean emailEnabled) {
    }
}
