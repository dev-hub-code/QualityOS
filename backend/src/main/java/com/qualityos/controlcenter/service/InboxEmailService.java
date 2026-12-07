package com.qualityos.controlcenter.service;

import com.qualityos.common.mail.EmailRequest;
import com.qualityos.common.mail.EmailService;
import com.qualityos.common.mail.EmailTemplate;
import com.qualityos.common.mail.MailGateway.MailDeliveryException;
import com.qualityos.identity.service.PlatformInvitations;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Emails Control Center notifications that their recipient wants by email. Each batch is held in the database while it
 * is sent, so two instances never send one twice; a crash between sending and recording sends that email again.
 */
@Service
public class InboxEmailService {

    private static final Logger log = LoggerFactory.getLogger(InboxEmailJob.class);
    private static final int BATCH = 100;

    private record Due(UUID id, String email, String fullName, String title, String body, String link) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmailService emails;
    private final String appUrl;

    InboxEmailService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, EmailService emails,
            @Value("${qualityos.app-url}") String appUrl) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.emails = emails;
        this.appUrl = appUrl;
    }

    /** Sends what is due now, and says how many it handled. */
    public int deliverDue() {
        List<Due> due = tx.execute(state -> jdbc.query("SELECT * FROM control_center.notification_emails_due(?)",
                (rows, row) -> new Due(rows.getObject("id", UUID.class), rows.getString("email"),
                        rows.getString("full_name"), rows.getString("title"), rows.getString("body"),
                        rows.getString("link")), BATCH));
        for (Due notification : due) {
            record(notification.id(), send(notification));
        }
        return due.size();
    }

    private String send(Due notification) {
        if (notification.email() == null) {
            return "SKIPPED";
        }
        Map<String, Object> variables = new HashMap<>();
        variables.put("title", notification.title());
        variables.put("body", notification.body() == null ? "" : notification.body());
        variables.put("recipientName", notification.fullName());
        variables.put("actionUrl", notification.link() == null ? appUrl : appUrl + notification.link());
        try {
            emails.send(new EmailRequest(PlatformInvitations.STAFF_TENANT, notification.email(), EmailTemplate.GENERAL,
                    variables));
            return "SENT";
        } catch (MailDeliveryException ex) {
            log.warn("Control Center notification email {} failed", notification.id(), ex);
            return "FAILED";
        }
    }

    private void record(UUID id, String outcome) {
        tx.executeWithoutResult(state ->
                jdbc.queryForObject("SELECT control_center.notification_email_result(?, ?)::text", String.class, id, outcome));
    }
}
