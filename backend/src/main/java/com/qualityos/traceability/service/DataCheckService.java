package com.qualityos.traceability.service;

import com.qualityos.identity.service.FacilityScope;
import com.qualityos.traceability.dto.TraceabilityDtos.DataCheck;
import com.qualityos.traceability.dto.TraceabilityDtos.DataCheckRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records made before a rule existed that do not meet it. It only reports them: each is put right through its own page,
 * by someone who may, with a reason. Row-level security keeps the queries to the caller's organisation.
 */
@Service
public class DataCheckService {

    /** More than this many are counted but not listed. */
    private static final int LISTED = 100;

    private static final String BATCH = "SELECT b.id, b.batch_number AS reference, %s AS detail, b.facility_id "
            + "FROM production_batches b JOIN products p ON p.id = b.product_id WHERE b.produced_quantity IS NOT NULL "
            + "AND b.status <> 'REJECTED' ";
    private static final String COUNTED = "EXISTS (SELECT 1 FROM units_of_measure u WHERE u.id = p.uom_id "
            + "AND lower(u.dimension) = 'count')";
    private static final String SERIALS_HERE = "(SELECT count(*) FROM finished_products f "
            + "WHERE f.production_batch_id = b.id AND f.dispatch_item_id IS NULL AND f.transfer_item_id IS NULL)";
    private static final String ON_HAND = "(b.produced_quantity - b.used_quantity - b.dispatched_quantity "
            + "- b.transferred_quantity)";
    private static final String TAKES = "p.serial_tracking <> 'NEVER' AND " + COUNTED;

    private record Check(String code, String link, String sql) {
    }

    private static final List<Check> CHECKS = List.of(
            new Check("BATCH_WITHOUT_EXPIRY", "/production-batches/",
                    BATCH.formatted("p.code || ', shelf life ' || p.shelf_life_days || ' days'")
                            + "AND p.shelf_life_days IS NOT NULL AND b.expiry_date IS NULL AND " + ON_HAND + " > 0"),
            new Check("SERIALS_INCOMPLETE", "/production-batches/",
                    BATCH.formatted("p.code || ', ' || " + SERIALS_HERE + " || ' of ' || trim_scale(" + ON_HAND
                            + ") || ' on hand have one'")
                            + "AND " + TAKES + " AND " + SERIALS_HERE + " < " + ON_HAND
                            + " AND (p.serial_tracking = 'ALWAYS' OR " + SERIALS_HERE + " > 0)"),
            new Check("SERIALS_LEFT_BEHIND", "/production-batches/",
                    BATCH.formatted("p.code || ', ' || " + SERIALS_HERE + " || ' numbers for ' || trim_scale(" + ON_HAND
                            + ") || ' on hand'")
                            + "AND " + TAKES + " AND " + SERIALS_HERE + " > " + ON_HAND),
            new Check("SERIALS_NOT_WANTED", "/production-batches/",
                    BATCH.formatted("p.code || ', ' || " + SERIALS_HERE + " || ' numbers'")
                            + "AND NOT (" + TAKES + ") AND " + SERIALS_HERE + " > 0"),
            new Check("BREAKDOWN_NOT_ON_MACHINE", "/manufacturing/machines/",
                    "SELECT m.id, m.code AS reference, 'Open breakdown; the machine is ' || lower(m.status) AS detail, "
                            + "d.facility_id FROM downtime_records d JOIN machines m ON m.id = d.machine_id "
                            + "WHERE d.ended_at IS NULL AND d.category = 'MACHINE_BREAKDOWN' "
                            + "AND m.status NOT IN ('BREAKDOWN', 'MAINTENANCE', 'INACTIVE')"),
            new Check("ORDER_OVER_PLAN_WITHOUT_REASON", "/manufacturing/work-orders/",
                    "SELECT o.id, o.work_order_number AS reference, trim_scale(t.ordered) || ' ordered, ' "
                            + "|| trim_scale(l.quantity) || ' planned' AS detail, o.facility_id FROM work_orders o "
                            + "JOIN production_plan_lines l ON l.id = o.plan_line_id "
                            + "JOIN (SELECT plan_line_id, sum(quantity) AS ordered FROM work_orders "
                            + "WHERE status <> 'CANCELLED' GROUP BY plan_line_id) t ON t.plan_line_id = l.id "
                            + "WHERE t.ordered > l.quantity AND o.status NOT IN ('CANCELLED', 'COMPLETED', "
                            + "'PARTIALLY_COMPLETED') AND NOT EXISTS (SELECT 1 FROM work_orders r WHERE "
                            + "r.plan_line_id = l.id AND r.status <> 'CANCELLED' AND r.over_plan_reason IS NOT NULL)"));

    private final NamedParameterJdbcTemplate jdbc;
    private final FacilityScope scope;

    DataCheckService(NamedParameterJdbcTemplate jdbc, FacilityScope scope) {
        this.jdbc = jdbc;
        this.scope = scope;
    }

    @Transactional(readOnly = true)
    public List<DataCheck> run() {
        Optional<Set<UUID>> allowed = scope.restriction();
        MapSqlParameterSource parameters = new MapSqlParameterSource("allowed", allowed.orElse(Set.of()));
        List<DataCheck> found = new ArrayList<>();
        for (Check check : CHECKS) {
            String sql = "SELECT c.*, count(*) OVER () AS total FROM (" + check.sql() + ") c"
                    + (allowed.isPresent() ? " WHERE c.facility_id IN (:allowed)" : "")
                    + " ORDER BY c.reference LIMIT " + LISTED;
            long[] total = {0};
            List<DataCheckRecord> records = jdbc.query(sql, parameters, (row, index) -> {
                total[0] = row.getLong("total");
                return new DataCheckRecord(row.getString("reference"), row.getString("detail"),
                        check.link() + row.getString("id"));
            });
            found.add(new DataCheck(check.code(), total[0], records));
        }
        return found;
    }
}
