package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.SalesDtos.Activity;
import com.qualityos.controlcenter.dto.SalesDtos.ActivityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ChangeLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ChangeOpportunityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ConvertLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.CreateLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.CreateOpportunityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.DiscountLimit;
import com.qualityos.controlcenter.dto.SalesDtos.DiscountLimitRequest;
import com.qualityos.controlcenter.dto.SalesDtos.StageWeight;
import com.qualityos.controlcenter.dto.SalesDtos.StageWeightRequest;
import com.qualityos.controlcenter.dto.SalesDtos.Lead;
import com.qualityos.controlcenter.dto.SalesDtos.Opportunity;
import com.qualityos.controlcenter.dto.SalesDtos.Plan;
import com.qualityos.controlcenter.dto.SalesDtos.Proposal;
import com.qualityos.controlcenter.dto.SalesDtos.ProposalApproval;
import com.qualityos.controlcenter.dto.SalesDtos.ProposalRequest;
import com.qualityos.controlcenter.dto.SalesDtos.SalesPerson;
import com.qualityos.controlcenter.dto.SalesDtos.Stage;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sales: leads, deals, activities and proposals. The database decides who sees and works on what, and will not let a
 * discount reach a customer without the approvals it needs; this turns its answers into responses.
 */
@Service
public class SalesService {

    private final JdbcTemplate jdbc;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    SalesService(JdbcTemplate jdbc, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // Leads

    public PageResponse<Lead> leads(String view, String status, String search, int page, int size) {
        return page("SELECT * FROM control_center.lead_page(?, ?, ?, ?, ?)", SalesService::lead, page, size, view, status,
                search);
    }

    public Lead lead(UUID id) {
        return one("SELECT * FROM control_center.lead_get(?)", SalesService::lead, "Lead", id);
    }

    public Lead create(CreateLeadRequest request) {
        return lead(id(call("SELECT control_center.lead_create(?, ?, ?, ?, ?, ?, ?, ?)", request.company(),
                request.contactName(), request.email(), request.phone(), request.source(), request.notes(),
                request.tenantId(), request.ownerId())));
    }

    public Lead change(UUID id, ChangeLeadRequest request) {
        call("SELECT control_center.lead_change(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, request.version(), request.company(),
                request.contactName(), request.email(), request.phone(), request.source(), request.status(),
                request.notes(), request.tenantId());
        return lead(id);
    }

    public Opportunity convert(UUID id, ConvertLeadRequest request) {
        return opportunity(id(call("SELECT control_center.lead_convert(?, ?, ?, ?, ?)", id, request.version(),
                request.name(), request.value(), request.expectedCloseOn())));
    }

    // Deals

    public PageResponse<Opportunity> opportunities(String view, String stage, String search, int page, int size) {
        return page("SELECT * FROM control_center.opportunity_page(?, ?, ?, ?, ?)", SalesService::opportunity, page, size,
                view, stage, search);
    }

    public Opportunity opportunity(UUID id) {
        return one("SELECT * FROM control_center.opportunity_get(?)", SalesService::opportunity, "Deal", id);
    }

    public Opportunity create(CreateOpportunityRequest request) {
        return opportunity(id(call("SELECT control_center.opportunity_create(?, ?, ?, ?, ?, ?)", request.name(),
                request.company(), request.tenantId(), request.value(), request.expectedCloseOn(), request.ownerId())));
    }

    public Opportunity change(UUID id, ChangeOpportunityRequest request) {
        call("SELECT control_center.opportunity_change(?, ?, ?, ?, ?, ?, ?, ?)", id, request.version(), request.name(),
                request.value(), request.expectedCloseOn(), request.tenantId(), request.stage(), request.lostReason());
        return opportunity(id);
    }

    public List<Stage> pipeline(String view) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sales_pipeline(?)", (rows, row) ->
                new Stage(rows.getString("stage"), rows.getLong("deals"), rows.getBigDecimal("value")), view));
    }

    public void reassign(String kind, UUID id, UUID owner) {
        call("SELECT control_center.sales_reassign(?, ?, ?)", kind, id, owner);
    }

    public List<SalesPerson> people() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sales_people()", (rows, row) ->
                new SalesPerson(uuid(rows, "id"), rows.getString("full_name"), rows.getBoolean("me"))));
    }

    // Activities

    public List<Activity> activities(String kind, UUID id) {
        if ("LEAD".equals(kind)) {
            lead(id);
        } else {
            opportunity(id);
        }
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sales_activities_of(?, ?)", (rows, row) ->
                new Activity(uuid(rows, "id"), rows.getString("kind"), rows.getString("body"),
                        instant(rows, "occurred_at"), rows.getString("author")), kind, id));
    }

    public List<Activity> record(String kind, UUID id, ActivityRequest request) {
        call("SELECT control_center.sales_activity_add(?, ?, ?, ?, ?)", kind, id, request.kind(), request.body(),
                request.occurredAt() == null ? null : Timestamp.from(request.occurredAt()));
        return activities(kind, id);
    }

    // Proposals

    public List<Plan> plans() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sales_plans()", (rows, row) ->
                new Plan(rows.getString("code"), rows.getString("name"), rows.getBigDecimal("monthly_price"),
                        rows.getBigDecimal("annual_price"))));
    }

    public List<Proposal> proposals(UUID opportunity) {
        if (opportunity != null) {
            opportunity(opportunity);
        }
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.proposals_of(?)",
                (rows, row) -> proposal(rows, List.of()), opportunity));
    }

    public Proposal proposal(UUID id) {
        Proposal found = tx.execute(state -> jdbc.query("SELECT * FROM control_center.proposals_of(NULL) WHERE id = ?",
                (rows, row) -> proposal(rows, List.of()), id)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Proposal", id.toString()));
        List<ProposalApproval> approvals = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.proposal_approvals_of(?)", (rows, row) -> new ProposalApproval(
                        uuid(rows, "request_id"), rows.getString("number"), rows.getString("rule_name"),
                        rows.getString("status"), instant(rows, "decided_at")), id));
        return new Proposal(found.id(), found.number(), found.opportunityId(), found.opportunityNumber(),
                found.opportunityName(), found.company(), found.planCode(), found.planName(), found.billingPeriod(),
                found.listPrice(), found.discountPercent(), found.netPrice(), found.validUntil(), found.notes(),
                found.status(), found.submittedAt(), found.createdBy(), found.createdAt(), found.updatedAt(),
                found.version(), approvals);
    }

    public Proposal propose(UUID opportunity, ProposalRequest request) {
        return proposal(id(call("SELECT control_center.proposal_save(?, ?, ?, ?, ?, ?, ?, ?, ?)", null, null, opportunity,
                request.planCode(), request.billingPeriod(), request.listPrice(), request.discountPercent(),
                request.validUntil(), request.notes())));
    }

    public Proposal revise(UUID id, ProposalRequest request) {
        if (request.version() == null) {
            throw new BusinessRuleException("Say which version of the proposal you changed.");
        }
        call("SELECT control_center.proposal_save(?, ?, ?, ?, ?, ?, ?, ?, ?)", id, request.version(), null,
                request.planCode(), request.billingPeriod(), request.listPrice(), request.discountPercent(),
                request.validUntil(), request.notes());
        return proposal(id);
    }

    public Proposal submit(UUID id, long version) {
        call("SELECT control_center.proposal_submit(?, ?)", id, version);
        return proposal(id);
    }

    public Proposal move(UUID id, long version, String status) {
        call("SELECT control_center.proposal_status(?, ?, ?)", id, version, status);
        return proposal(id);
    }

    // Limits

    public List<DiscountLimit> limits() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.discount_limit_list()", (rows, row) ->
                new DiscountLimit(uuid(rows, "rule_id"), rows.getString("rule_code"), rows.getString("rule_name"),
                        rows.getString("approver_permission"), rows.getBigDecimal("above_percent"), rows.getLong("version"))));
    }

    public List<DiscountLimit> changeLimit(UUID rule, DiscountLimitRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.discount_limit_save(?, ?, ?, ?, ?, ?)", rule, request.version(),
                request.abovePercent(), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY));
        return limits();
    }

    // Stage weights

    public List<StageWeight> weights() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sales_stage_weight_list()", (rows, row) ->
                new StageWeight(rows.getString("stage"), rows.getBigDecimal("weight_percent"), rows.getLong("version"),
                        instant(rows, "updated_at"))));
    }

    public List<StageWeight> changeWeight(String stage, StageWeightRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.sales_stage_weight_save(?, ?, ?, ?, ?, ?)", stage, request.version(),
                request.weightPercent(), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY));
        return weights();
    }

    // Plumbing

    private String call(String sql, Object... arguments) {
        String outcome = guarded(() -> tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments)));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Sales record", "");
            case "READ_ONLY" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "This belongs to someone else. You may read it; a Sales Manager may change it.");
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only a Sales Manager gives leads and deals to someone else.");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "NOT_SALES" -> new BusinessRuleException("Choose someone who works in sales.");
            case "COMPANY" -> new BusinessRuleException("Name the company.");
            case "NAME" -> new BusinessRuleException("Name the deal.");
            case "VALUE" -> new BusinessRuleException("A deal's value cannot be negative.");
            case "SOURCE", "LEAD_STATUS", "STAGE", "PERIOD", "ACTIVITY" ->
                    new BusinessRuleException("Choose one of the values offered.");
            case "UNKNOWN_ORGANISATION" -> new BusinessRuleException("Choose an organisation that exists.");
            case "CONVERTED" -> new BusinessRuleException("This lead is already converted or disqualified.");
            case "CLOSED_DEAL" -> new BusinessRuleException("This deal is closed. A won or lost deal stays as it is.");
            case "LOST_REASON" -> new BusinessRuleException("Say why the deal was lost.");
            case "BODY" -> new BusinessRuleException("Say what happened.");
            case "FUTURE" -> new BusinessRuleException("An activity cannot be in the future.");
            case "LOCKED" -> new BusinessRuleException(
                    "This proposal is submitted. Its price cannot change: withdraw it and draft another.");
            case "PRICE" -> new BusinessRuleException("This plan has no list price: enter one.");
            case "DISCOUNT" -> new BusinessRuleException("A discount is 0 to 100%.");
            case "VALID_UNTIL" -> new BusinessRuleException("A proposal cannot be valid only until a day that has passed.");
            case "PROPOSAL_STEP" -> new BusinessRuleException(
                    "A proposal is sent once approved, and accepted or declined once sent.");
            case "LIMIT" -> new BusinessRuleException("A limit is 0 to 99.99%.");
            case "WEIGHT" -> new BusinessRuleException("A weight is 0 to 100%.");
            case "ORDER" -> new BusinessRuleException(
                    "A later stage is never weighted below an earlier one. Change the other stages first.");
            case "REASON" -> new BusinessRuleException("Give a reason.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    /** The database's own lock on discounts speaks for itself. */
    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (DataIntegrityViolationException ex) {
            String message = String.valueOf(ex.getMostSpecificCause().getMessage());
            if (message.contains("lacks an approval its discount needs")) {
                throw new BusinessRuleException("This discount needs approvals it does not have. Withdraw it and "
                        + "submit it again so the current limits apply.");
            }
            throw ex;
        }
    }

    private static UUID id(String outcome) {
        return UUID.fromString(outcome);
    }

    private <T> PageResponse<T> page(String sql, RowMapper<T> mapper, int page, int size, Object... filters) {
        List<Long> total = new ArrayList<>();
        Object[] arguments = new Object[filters.length + 2];
        System.arraycopy(filters, 0, arguments, 0, filters.length);
        arguments[filters.length] = size;
        arguments[filters.length + 1] = (int) Math.min((long) page * size, Integer.MAX_VALUE);
        List<T> items = tx.execute(state -> jdbc.query(sql, (rows, row) -> {
            total.add(rows.getLong("total"));
            return mapper.mapRow(rows, row);
        }, arguments));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    private <T> T one(String sql, RowMapper<T> mapper, String what, UUID id) {
        return tx.execute(state -> jdbc.query(sql, mapper, id)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(what, id.toString()));
    }

    private static Lead lead(ResultSet rows, int row) throws SQLException {
        return new Lead(uuid(rows, "id"), rows.getString("number"), rows.getString("company"),
                rows.getString("contact_name"), rows.getString("email"), rows.getString("phone"), rows.getString("source"),
                rows.getString("status"), rows.getString("notes"), uuid(rows, "tenant_id"), rows.getString("organisation"),
                uuid(rows, "owner_id"), rows.getString("owner_name"), uuid(rows, "opportunity_id"),
                instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"));
    }

    private static Opportunity opportunity(ResultSet rows, int row) throws SQLException {
        return new Opportunity(uuid(rows, "id"), rows.getString("number"), rows.getString("name"),
                rows.getString("company"), uuid(rows, "lead_id"), rows.getString("lead_number"), uuid(rows, "tenant_id"),
                rows.getString("organisation"), rows.getString("stage"), rows.getBigDecimal("value"),
                date(rows, "expected_close_on"), rows.getString("lost_reason"), instant(rows, "closed_at"),
                uuid(rows, "owner_id"), rows.getString("owner_name"), rows.getLong("proposals"),
                instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"));
    }

    private static Proposal proposal(ResultSet rows, List<ProposalApproval> approvals) throws SQLException {
        return new Proposal(uuid(rows, "id"), rows.getString("number"), uuid(rows, "opportunity_id"),
                rows.getString("opportunity_number"), rows.getString("opportunity_name"), rows.getString("company"),
                rows.getString("plan_code"), rows.getString("plan_name"), rows.getString("billing_period"),
                rows.getBigDecimal("list_price"), rows.getBigDecimal("discount_percent"), rows.getBigDecimal("net_price"),
                date(rows, "valid_until"), rows.getString("notes"), rows.getString("status"), instant(rows, "submitted_at"),
                rows.getString("created_by_name"), instant(rows, "created_at"), instant(rows, "updated_at"),
                rows.getLong("version"), approvals);
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        Date value = rows.getDate(column);
        return value == null ? null : value.toLocalDate();
    }
}
