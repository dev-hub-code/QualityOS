package com.qualityos.subscription.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.event.ApprovalDecided;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.ReasonRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.RefundRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SavePlanRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refunds, credit notes, plan changes and closings held for a second person. Once approved, the approver's own request
 * carries the action out, as they would have; if it can no longer be done, whoever asked is told why. Should the
 * application stop before it is done, the held-actions job takes it up again as the approver, and each action makes its
 * change only once however often it is run.
 */
@Service
public class HeldActions {

    private static final Logger log = LoggerFactory.getLogger(HeldActions.class);

    public record HeldAction(UUID id, String kind, UUID subjectId, BigDecimal amount, String summary, String requestedBy,
            String status, String result, UUID approvalId, String approval, Instant createdAt, Instant resolvedAt) {
    }

    public record RefundLimit(BigDecimal amount, long version) {
    }

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformService platform;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    HeldActions(JdbcTemplate jdbc, JsonMapper json, PlatformService platform, PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.platform = platform;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** An organisation's, or, with no organisation, those of plans. */
    public List<HeldAction> list(UUID tenant) {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.held_action_list(?)", (rows, row) ->
                new HeldAction(rows.getObject("id", UUID.class), rows.getString("kind"),
                        rows.getObject("subject_id", UUID.class), rows.getBigDecimal("amount"), rows.getString("summary"),
                        rows.getString("requested_by"), rows.getString("status"), rows.getString("result"),
                        rows.getObject("approval_id", UUID.class), rows.getString("approval"),
                        rows.getTimestamp("created_at").toInstant(),
                        rows.getTimestamp("resolved_at") == null ? null : rows.getTimestamp("resolved_at").toInstant()),
                tenant));
    }

    public RefundLimit refundLimit() {
        return tx.execute(status -> jdbc.queryForObject("SELECT * FROM control_center.refund_limit_get()",
                (rows, row) -> new RefundLimit(rows.getBigDecimal("refund_limit"), rows.getLong("version"))));
    }

    /** Only a Super Admin changes it. */
    public RefundLimit setRefundLimit(long version, BigDecimal amount, String reason, String address) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.refund_limit_set(?, ?, ?, ?, ?)", String.class, version, amount, reason, address,
                MDC.get(CorrelationIdFilter.MDC_KEY)));
        switch (String.valueOf(outcome)) {
            case "OK" -> { }
            case "NOT_SUPER" -> throw new QualityOsException(ErrorCode.FORBIDDEN, "Only a Super Admin changes the limit.");
            case "STALE" -> throw new ConflictException("Someone else changed the limit. Reload it and try again.");
            case "AMOUNT" -> throw new BusinessRuleException("Give an amount of 0 or more.");
            case "REASON" -> throw new BusinessRuleException("Say why, in up to 500 characters.");
            default -> throw new IllegalStateException("Unexpected outcome " + outcome);
        }
        return refundLimit();
    }

    /** Carries out what an approval held back, once it is approved, as whoever approved it. */
    @EventListener
    public void onDecided(ApprovalDecided decided) {
        carryOut(decided.requestId());
    }

    private static final int DUE_AT_ONCE = 20;

    private record Due(UUID request, UUID approver) {
    }

    /**
     * For the held-actions job: approved actions nobody is carrying out, because the application stopped first or a
     * runner's claim ran out, each carried out as whoever approved it. Returns how many requests it took up.
     */
    public int carryOutDue() {
        List<Due> due = tx.execute(status -> jdbc.query("SELECT * FROM control_center.held_actions_due(?)",
                (rows, row) -> new Due(rows.getObject("request_id", UUID.class), rows.getObject("user_id", UUID.class)),
                DUE_AT_ONCE));
        int taken = 0;
        for (Due action : due) {
            try {
                TenantContext.runAs(null, action.approver(), () -> carryOut(action.request()));
                taken++;
            } catch (RuntimeException failure) {
                // Left claimed: tried again once the claim runs out, and given up on after three tries.
                log.warn("Approved action of request {} could not be carried out yet", action.request(), failure);
            }
        }
        return taken;
    }

    private void carryOut(UUID request) {
        List<Approved> approved = tx.execute(status -> jdbc.query(
                "SELECT * FROM control_center.held_action_claim(?)", (rows, row) -> new Approved(
                        rows.getObject("id", UUID.class), rows.getString("kind"), rows.getObject("tenant_id", UUID.class),
                        rows.getObject("subject_id", UUID.class), rows.getString("payload")), request));
        for (Approved action : approved) {
            String result;
            boolean done;
            try {
                result = run(action);
                done = true;
            } catch (RuntimeException failure) {
                log.info("Approved action {} could not be carried out: {}", action.id(), failure.getMessage());
                result = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                done = false;
            }
            String said = result;
            boolean finished = done;
            tx.executeWithoutResult(status -> jdbc.queryForObject("SELECT control_center.held_action_finish(?, ?, ?)::text",
                    String.class, action.id(), finished, said));
        }
    }

    private record Approved(UUID id, String kind, UUID tenant, UUID subject, String payload) {
    }

    private String run(Approved action) {
        return switch (action.kind()) {
            case "CREDIT_NOTE" -> "Issued credit note " + platform.issueCreditNoteNow(action.tenant(), action.subject(),
                    json.readValue(action.payload(), CreditNoteRequest.class), action.id()).creditNoteNumber();
            case "REFUND_PAYMENT" -> "Refund " + platform.refundUnappliedNow(action.tenant(), action.subject(),
                    json.readValue(action.payload(), RefundRequest.class), action.id()).status().toLowerCase();
            case "PLAN_SAVE" -> "Saved " + platform.savePlanNow(action.subject(),
                    json.readValue(action.payload(), SavePlanRequest.class), action.id()).name();
            case "ORG_CLOSE" -> platform.closeOrganisationNow(action.tenant(),
                    json.readValue(action.payload(), ReasonRequest.class), action.id());
            default -> throw new IllegalStateException("Unknown held action " + action.kind());
        };
    }
}
