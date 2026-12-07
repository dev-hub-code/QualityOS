package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.NotificationDtos.Notification;
import com.qualityos.controlcenter.dto.NotificationDtos.Preference;
import com.qualityos.controlcenter.dto.NotificationDtos.Unread;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An operator's Control Center notifications. The database raises them as things happen and only ever shows a person
 * their own; this reads and marks them.
 */
@Service
public class InboxService {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    InboxService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<Notification> inbox(boolean unread, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Notification> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.notification_page(?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    Timestamp created = rows.getTimestamp("created_at");
                    return new Notification(rows.getObject("id", UUID.class), rows.getString("type"),
                            rows.getString("title"), rows.getString("body"), rows.getString("link"),
                            created.toInstant(), rows.getBoolean("read"));
                }, unread, size, (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public Unread unread() {
        Long count = tx.execute(state -> jdbc.queryForObject("SELECT control_center.notification_unread()", Long.class));
        return new Unread(count == null ? 0 : count);
    }

    public void read(UUID id) {
        String outcome = tx.execute(state -> jdbc.queryForObject("SELECT control_center.notification_read(?)",
                String.class, id));
        if ("NOT_FOUND".equals(outcome)) {
            throw new ResourceNotFoundException("Notification", id.toString());
        }
    }

    public void readAll() {
        tx.execute(state -> jdbc.queryForObject("SELECT control_center.notification_read(NULL)", String.class));
    }

    public List<Preference> preferences() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.notification_preferences()", (rows, row) ->
                new Preference(rows.getString("type"), rows.getString("name"), rows.getString("description"),
                        rows.getBoolean("email_enabled"))));
    }

    public List<Preference> prefer(String type, boolean email) {
        String outcome = tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.notification_preference_set(?, ?)", String.class, type, email));
        if ("UNKNOWN_TYPE".equals(outcome)) {
            throw new BusinessRuleException("There is no such kind of notification.");
        }
        if ("NOT_FOUND".equals(outcome)) {
            throw new ResourceNotFoundException("Employee", "");
        }
        return preferences();
    }
}
