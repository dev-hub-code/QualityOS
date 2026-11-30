package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Runs the migrations on an empty database of their own, so that each test sees them apply from the start. */
class MigrationIT extends AbstractIntegrationTest {

    private record Database(String url, Flyway flyway, JdbcTemplate owner) {
    }

    private Database emptyDatabase() {
        String name = "migration_" + UUID.randomUUID().toString().replace("-", "");
        asDatabaseSuperuser().execute("CREATE DATABASE " + name + " OWNER qualityos_migrator");
        String url = databaseUrl().replaceFirst("/qualityos\\b", "/" + name);
        Flyway flyway = Flyway.configure()
                .dataSource(url, "qualityos_migrator", "migrator")
                .locations("classpath:db/migration")
                .placeholders(java.util.Map.of("approle", "qualityos_app"))
                .load();
        return new Database(url, flyway, new JdbcTemplate(new DriverManagerDataSource(url, superuser(), superuserPassword())));
    }

    @Test
    void everyMigrationAppliesToAnEmptyDatabaseAndValidates() {
        Database database = emptyDatabase();
        assertThat(database.flyway().migrate().success).isTrue();
        database.flyway().validate();
        assertThat(database.flyway().info().pending()).isEmpty();
    }

    @Test
    void obsoleteAndDuplicateTablesWereNeverCreated() {
        Database database = emptyDatabase();
        database.flyway().migrate();
        assertThat(database.owner().queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN ('email_verification_tokens', 'email_preferences', 'email_templates')
                """, String.class)).isEmpty();
        assertThat(database.owner().queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name IN ('account_tokens', 'notification_preferences')
                """, String.class)).hasSize(2);
    }

    /** Billing records made before V85: what was already credited, ended or never applied is marked so. */
    @Test
    void billingRecordsFromBeforeCreditCountedOnceArePutRight() {
        Database database = emptyDatabase();
        Flyway.configure().configuration(database.flyway().getConfiguration()).target("84").load().migrate();
        // Rows as the application wrote them, without the organisation and plans they belong to. Tenant 1 changed plan
        // ten days into Growth; tenant 2 was refunded with access ended; tenant 3 never changed anything.
        database.owner().execute("""
                DO $$ DECLARE c record; BEGIN
                    FOR c IN SELECT conrelid::regclass AS tbl, conname FROM pg_constraint WHERE contype = 'f'
                        AND conrelid::regclass::text IN ('subscription_invoices', 'payment_transactions',
                            'gateway_orders', 'credit_notes') LOOP
                        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', c.tbl, c.conname);
                    END LOOP;
                END $$;
                CREATE FUNCTION pg_temp.u(n int) RETURNS uuid LANGUAGE sql AS
                    $$ SELECT lpad(n::text, 32, '0')::uuid $$;
                CREATE FUNCTION pg_temp.bill(n int, tenant int, plan int, amount numeric, status text, credit numeric,
                    paid interval, ends interval) RETURNS void LANGUAGE sql AS $$
                    INSERT INTO subscription_invoices (id, tenant_id, subscription_id, invoice_number, plan_id, plan_name,
                        billing_cycle, amount, tax_percent, tax_amount, total, status, buyer_name, issued_on, due_on,
                        paid_at, period_starts_at, period_ends_at, tax_treatment, list_price, proration_credit,
                        proration_note)
                    VALUES (pg_temp.u(n), pg_temp.u(tenant), pg_temp.u(tenant), 'B-' || n, pg_temp.u(plan), 'Plan',
                        'MONTHLY', amount, 0, 0, amount, status, 'Buyer', current_date - 40, current_date - 33,
                        now() + paid, now() + paid, now() + ends, 'UNDETERMINED', amount + coalesce(credit, 0), credit,
                        CASE WHEN credit IS NOT NULL THEN 'Unused' END) $$;
                SELECT pg_temp.bill(11, 1, 91, 3000, 'PAID', NULL, '-10 days', '20 days');
                SELECT pg_temp.bill(12, 1, 92, 7000, 'PAID', 2000, '0 days', '30 days');
                SELECT pg_temp.bill(21, 2, 91, 3000, 'PAID', NULL, '-10 days', '20 days');
                SELECT pg_temp.bill(31, 3, 91, 3000, 'PAID', NULL, '-10 days', '20 days');
                SELECT pg_temp.bill(32, 3, 91, 3000, 'PAID', NULL, '-40 days', '-10 days');
                SELECT pg_temp.bill(33, 3, 91, 3000, 'ISSUED', NULL, NULL, NULL);
                SELECT pg_temp.bill(34, 3, 91, 3000, 'VOID', NULL, NULL, NULL);
                INSERT INTO credit_notes (id, tenant_id, credit_note_number, invoice_id, amount, tax_amount, total, reason,
                    issued_on, ends_access) VALUES (pg_temp.u(22), pg_temp.u(2), 'CN-1', pg_temp.u(21), 100, 0, 100, 'x',
                    current_date, true);
                INSERT INTO gateway_orders (id, tenant_id, invoice_id, provider, gateway_order_id, amount, status, expires_at)
                SELECT pg_temp.u(n), pg_temp.u(3), pg_temp.u(invoice), 'RAZORPAY', 'QOS-' || n, 3000, 'PAID', now()
                FROM (VALUES (41, 31), (42, 33), (43, 34)) v(n, invoice);
                INSERT INTO payment_transactions (id, tenant_id, invoice_id, provider, provider_reference, amount, status,
                    occurred_at) VALUES (pg_temp.u(51), pg_temp.u(3), pg_temp.u(31), 'RAZORPAY', 'pay_1', 3000, 'SUCCEEDED',
                    now());
                """);
        database.flyway().migrate();

        assertThat(database.owner().queryForList("SELECT invoice_number || ' ' || credited_amount || ' ' "
                + "|| (credited_at IS NOT NULL) FROM subscription_invoices ORDER BY 1", String.class)).containsExactly(
                "B-11 2000.00 true", "B-12 0.00 false", "B-21 0.00 true", "B-31 0.00 false", "B-32 0.00 false",
                "B-33 0.00 false", "B-34 0.00 false");
        assertThat(database.owner().queryForList("SELECT gateway_order_id || ' ' || status || ' ' "
                + "|| coalesce(payment_id, '-') FROM gateway_orders ORDER BY 1", String.class)).containsExactly(
                "QOS-41 PAID pay_1", "QOS-42 ACTIVE -", "QOS-43 NEEDS_REVIEW -");
        assertThat(database.owner().queryForList("SELECT relname FROM pg_class WHERE relname IN ('subscription_invoices', "
                + "'payment_transactions', 'gateway_orders', 'credit_notes') AND relforcerowsecurity", String.class)).hasSize(4);
    }

    @Test
    void blankLegalNamesAndSecondPaymentsFromBeforeV86ArePutRight() {
        Database database = emptyDatabase();
        Flyway.configure().configuration(database.flyway().getConfiguration()).target("85").load().migrate();
        database.owner().execute("""
                INSERT INTO tenants (id, name, legal_name) VALUES
                    (lpad('1', 32, '0')::uuid, 'One', '  '), (lpad('2', 32, '0')::uuid, 'Two', 'Two Limited');
                DO $$ DECLARE c record; BEGIN
                    FOR c IN SELECT conname FROM pg_constraint WHERE contype = 'f'
                        AND conrelid = 'gateway_orders'::regclass LOOP
                        EXECUTE format('ALTER TABLE gateway_orders DROP CONSTRAINT %I', c.conname);
                    END LOOP;
                END $$;
                INSERT INTO gateway_orders (id, tenant_id, invoice_id, provider, gateway_order_id, amount, status, expires_at)
                SELECT gen_random_uuid(), lpad('1', 32, '0')::uuid, gen_random_uuid(), 'RAZORPAY', r, 500, 'NEEDS_REVIEW',
                    now() FROM (VALUES ('QOS-1'), ('QOS-1#pay_2')) v(r);
                """);
        database.flyway().migrate();
        assertThat(database.owner().queryForList("SELECT coalesce(legal_name, '-') FROM tenants WHERE name IN "
                + "('One', 'Two') ORDER BY name", String.class)).containsExactly("-", "Two Limited");
        // An order's own amount is never taken for what came in.
        assertThat(database.owner().queryForList("SELECT gateway_order_id || ' ' || coalesce(received_amount::text, '-') "
                + "FROM gateway_orders ORDER BY 1", String.class)).containsExactly("QOS-1 -", "QOS-1#pay_2 500.00");
        assertThat(database.owner().queryForList("SELECT relname FROM pg_class WHERE relname IN ('tenants', "
                + "'gateway_orders') AND relforcerowsecurity", String.class)).hasSize(2);
    }

    /**
     * A foreign key the application looks rows up by needs an index leading with it (after tenant_id, which every query
     * has under RLS). These are only checked when a parent row is deleted, which reference rows never are, so they are
     * left unindexed on purpose. A new key either gets an index or joins this list after review.
     */
    private static final java.util.Set<String> UNINDEXED_BY_DESIGN = java.util.Set.of(
            "audit_findings.audit_item_id",
            "audits.next_audit_id",
            "batch_relationships.entered_uom_id",
            "bom_lines.uom_id",
            // Units are looked up by id; no unit is ever removed. (Unit conversions, V80.)
            "item_unit_conversions.uom_id",
            "material_receipt_items.entered_uom_id",
            "purchase_order_items.entered_uom_id",
            "work_orders.entered_uom_id",
            "dispatch_items.entered_uom_id",
            "stock_transfer_items.entered_uom_id",
            "dispatch_reversal_items.entered_uom_id",
            "capa_actions.owner_id",
            "corrective_actions.closed_by",
            "corrective_actions.owner_id",
            "inspection_parameters.uom_id",
            "inspections.template_version_id",
            "material_correction_approvals.approver_id",
            "material_corrections.replacement_relationship_id",
            "material_receipt_items.purchase_order_item_id",
            "material_receipt_items.uom_id",
            "material_reservations.uom_id",
            "material_reservations.work_order_material_id",
            "material_specifications.uom_id",
            "materials.category_id",
            "materials.uom_id",
            "non_conformances.assigned_to",
            "non_conformances.closed_by",
            "non_conformances.defect_category_id",
            "non_conformances.rejected_uom_id",
            "non_conformances.verification_requested_by",
            "platform_admins.added_by",
            "product_materials.uom_id",
            "product_specifications.uom_id",
            "products.category_id",
            "products.uom_id",
            "purchase_order_items.uom_id",
            "rework_orders.reinspection_id",
            "rework_orders.source_inspection_id",
            "rework_orders.uom_id",
            "subscription_invoices.subscription_id",
            "suppliers.category_id",
            "support_access_events.grant_id",
            "support_notes.author_id",
            "support_tickets.opened_by",
            "work_centers.production_line_id",
            "work_order_material_movements.lot_id",
            "work_order_material_movements.reservation_id",
            "work_order_material_movements.source_batch_id",
            "work_order_material_movements.uom_id",
            "work_order_material_movements.work_order_material_id",
            "work_order_materials.uom_id",
            "work_order_quality_gates.checkpoint_id",
            "work_orders.production_line_id",
            "work_orders.uom_id");

    /** Shared rows of these have no tenant, so a link to them cannot include one. */
    private static final java.util.Set<String> SHARED_ROWS = java.util.Set.of("units_of_measure", "roles");

    @Test
    void linksBetweenOrganisationsRecordsIncludeTheTenant() {
        List<String> unscoped = asDatabaseSuperuser().queryForList("""
                SELECT c.conrelid::regclass || '.' || c.conname || ' -> ' || c.confrelid::regclass
                FROM pg_constraint c
                WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                  AND c.confrelid::regclass::text <> ALL (?)
                  AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.conrelid
                      AND a.attname = 'tenant_id' AND NOT a.attisdropped)
                  AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.confrelid
                      AND a.attname = 'tenant_id' AND NOT a.attisdropped)
                  AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.conrelid
                      AND a.attname = 'tenant_id' AND a.attnum = ANY (c.conkey))
                ORDER BY 1
                """, String.class, (Object) SHARED_ROWS.toArray(String[]::new));
        assertThat(unscoped).as("foreign keys between tenant tables that leave out tenant_id").isEmpty();
    }

    @Test
    void everyForeignKeyIsIndexedOrReviewed() {
        List<String> unindexed = asDatabaseSuperuser().queryForList("""
                WITH fk AS (
                    SELECT c.conrelid::regclass::text AS tbl, a.attname AS col
                    FROM pg_constraint c
                    JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[array_length(c.conkey, 1)]
                    WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                ), idx AS (
                    SELECT i.indrelid::regclass::text AS tbl, array_agg(a.attname ORDER BY k.n) AS cols
                    FROM pg_index i CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY k(attnum, n)
                    JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = k.attnum
                    WHERE k.n <= 2 GROUP BY i.indexrelid, i.indrelid
                )
                SELECT DISTINCT fk.tbl || '.' || fk.col FROM fk
                WHERE fk.col <> 'tenant_id' AND NOT EXISTS (SELECT 1 FROM idx WHERE idx.tbl = fk.tbl
                    AND (idx.cols[1] = fk.col OR (idx.cols[1] = 'tenant_id' AND idx.cols[2] = fk.col)))
                """, String.class);
        assertThat(unindexed).allMatch(UNINDEXED_BY_DESIGN::contains,
                "indexed, or listed in UNINDEXED_BY_DESIGN after review");
    }
}
