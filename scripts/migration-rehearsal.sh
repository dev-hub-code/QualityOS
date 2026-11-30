#!/usr/bin/env bash
# Rehearses the billing migrations V85 to V87 on generated data, in a throwaway Postgres. Touches no other database.
#
#   1. Migrates an empty database to V84 as the migrator role, which is not a superuser, and fills it.
#   2. Backs it up, restores the backup, and checks that the copy is identical.
#   3. Runs V86 with an error at its end, and checks that nothing of it stays.
#   4. Migrates to V87, timing each step, and checks what every row should have become.
#   5. Migrates the restored copy too, and checks that it ends the same.
#   6. Restores the backup once more, which is how a bad deployment would be undone.
#
# The SQL files are run by psql, each in one transaction, rather than by Flyway.
#
# Usage: scripts/migration-rehearsal.sh [organisations]     (default 5000, with 40 invoices each)
set -euo pipefail
cd "$(dirname "$0")/.."

ORGS=${1:-5000}
C=qualityos-rehearsal
OUT=$(mktemp -d)
MIGRATIONS=backend/src/main/resources/db/migration
FAILED=0
say() { printf '%s  %s\n' "$(date +%T)" "$*"; }
check() { if [[ $2 == "$3" ]]; then say "ok    $1: $2"; else say "FAIL  $1: $2, expected $3"; FAILED=1; fi; }
now() { date +%s.%N; }
since() { awk -v a="$1" -v b="$(now)" 'BEGIN { printf "%.1fs", b - a }'; }
psql_in() { local db=$1; shift; docker exec -i "$C" psql -U postgres -d "$db" -v ON_ERROR_STOP=1 -Atq "$@"; }
cleanup() { docker rm -f "$C" >/dev/null 2>&1 || true; rm -rf "$OUT"; }
trap cleanup EXIT

version_of() { basename "$1" | sed -E 's/V([0-9]+)__.*/\1/'; }
sql_of() { sed "s/\${approle}/qualityos_app/g; s/\${flyway:user}/qualityos_migrator/g; s/\${flyway:database}/$2/g" "$1"; }
as_migrator() { docker exec -i "$C" psql -U qualityos_migrator -d "$1" -1 -q -v ON_ERROR_STOP=1; }
migrate() { # database, after, up to, quiet
  local file n started
  for file in $(ls "$MIGRATIONS"/V*.sql | sort -V); do
    n=$(version_of "$file")
    (( n > $2 && n <= $3 )) || continue
    started=$(now)
    sql_of "$file" "$1" | as_migrator "$1" >/dev/null 2>"$OUT/err" || { cat "$OUT/err"; exit 1; }
    [[ ${4:-} == quiet ]] || say "V$n took $(since "$started")"
  done
}
# Every value of every row of every table, whatever order they are stored in.
checksum() { # database
  local t
  for t in $(psql_in "$1" -c "SELECT relname FROM pg_class WHERE relkind = 'r' AND relnamespace = 'public'::regnamespace ORDER BY 1"); do
    echo "$t $(psql_in "$1" -c "SELECT count(*) || ' ' || coalesce(sum(hashtextextended(t::text, 0)), 0) FROM \"$t\" t")"
  done
}

docker rm -f "$C" >/dev/null 2>&1 || true
docker run -d --name "$C" --shm-size=512m -e POSTGRES_PASSWORD="$(head -c 18 /dev/urandom | base64)" postgres:18-alpine >/dev/null
for _ in $(seq 60); do docker exec "$C" psql -h 127.0.0.1 -U postgres -c 'SELECT 1' >/dev/null 2>&1 && break; sleep 1; done
psql_in postgres -c "CREATE ROLE qualityos_migrator LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE" \
  -c "CREATE ROLE qualityos_app LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE" \
  -c "CREATE DATABASE rehearsal OWNER qualityos_migrator"

# 1. Data -----------------------------------------------------------------------------------------------------------
say "Migrating an empty database to V84"
migrate rehearsal 0 84 quiet
say "Generating $ORGS organisations with 40 invoices each"
# By organisation number o: o % 10 = 1 changed plan half way through invoice 39 and was given credit; o % 10 = 2 did
# without credit; o % 10 = 3 was refunded with its access ended half way through invoice 40; o % 10 = 4 has invoice 40
# unpaid with money never applied (the old defect); o % 10 = 5 paid invoice 40 by hand as well as through the gateway;
# o % 10 = 6 has a blank legal name; o % 10 = 7 has a blank buyer name on its invoices.
psql_in rehearsal <<SQL
SET session_replication_role = replica;
SET synchronous_commit = off;
CREATE FUNCTION pg_temp.u(kind int, o int, n int) RETURNS uuid IMMUTABLE LANGUAGE sql AS
  \$\$ SELECT (lpad(to_hex(kind), 8, '0') || '-0000-7000-8000-' || lpad(to_hex(o), 8, '0') || lpad(to_hex(n), 4, '0'))::uuid \$\$;
INSERT INTO tenants (id, name, legal_name)
  SELECT pg_temp.u(1, o, 0), 'Org ' || o, CASE o % 10 WHEN 6 THEN ' ' ELSE 'Org ' || o || ' Limited' END
  FROM generate_series(1, $ORGS) o;
INSERT INTO subscriptions (id, tenant_id, plan_id, status, billing_cycle, current_period_ends_at)
  SELECT pg_temp.u(2, o, 0), pg_temp.u(1, o, 0), (SELECT id FROM subscription_plans WHERE code = 'GROWTH'), 'ACTIVE',
         'MONTHLY', date_trunc('day', now()) + interval '20 days' FROM generate_series(1, $ORGS) o;
-- Invoice n covers 30 days. Invoice 40 ends in 20 days, unless it began early because the plan changed.
CREATE TEMP TABLE i AS
  SELECT o, n, o % 10 AS k, (n = 40 AND o % 10 IN (1, 2)) AS changed,
         date_trunc('day', now()) + interval '20 days' - (41 - n) * interval '30 days'
           - CASE WHEN n = 40 AND o % 10 IN (1, 2) THEN interval '15 days' ELSE interval '0' END AS starts
  FROM generate_series(1, $ORGS) o, generate_series(1, 40) n;
INSERT INTO subscription_invoices (id, tenant_id, subscription_id, invoice_number, plan_id, plan_name, billing_cycle,
    amount, tax_percent, tax_amount, total, status, buyer_name, issued_on, due_on, paid_at, period_starts_at,
    period_ends_at, tax_treatment, list_price, proration_credit, proration_note, created_at)
  SELECT pg_temp.u(3, o, n), pg_temp.u(1, o, 0), pg_temp.u(2, o, 0), 'BILL-' || o || '-' || n,
         (SELECT id FROM subscription_plans WHERE code = CASE WHEN changed THEN 'PROFESSIONAL' ELSE 'GROWTH' END),
         CASE WHEN changed THEN 'Professional' ELSE 'Growth' END, 'MONTHLY', x.amount, 18, x.amount * 0.18,
         x.amount * 1.18, CASE WHEN n = 40 AND k = 4 THEN 'ISSUED' ELSE 'PAID' END,
         CASE k WHEN 7 THEN '' ELSE 'Org ' || o END, starts::date, starts::date + 7,
         CASE WHEN n = 40 AND k = 4 THEN NULL ELSE starts END, starts, starts + interval '30 days', 'UNDETERMINED',
         CASE WHEN changed THEN 9000 END, CASE WHEN changed AND k = 1 THEN 500 END,
         CASE WHEN changed AND k = 1 THEN 'Unused time' END, starts
  FROM i, LATERAL (SELECT (CASE WHEN changed AND k = 1 THEN 8500 WHEN changed THEN 9000 ELSE 1000 END)::numeric AS amount) x;
INSERT INTO gateway_orders (id, tenant_id, invoice_id, provider, gateway_order_id, amount, status, expires_at)
  SELECT pg_temp.u(4, o, n), pg_temp.u(1, o, 0), pg_temp.u(3, o, n), 'RAZORPAY', 'QOS-' || o || '-' || n, 1180, 'PAID',
         starts + interval '1 hour' FROM i;
INSERT INTO payment_transactions (id, tenant_id, invoice_id, provider, provider_reference, amount, status, occurred_at)
  SELECT pg_temp.u(5, o, n), pg_temp.u(1, o, 0), pg_temp.u(3, o, n),
         CASE WHEN n = 40 AND k = 5 THEN 'MANUAL' ELSE 'RAZORPAY' END, 'pay_' || o || '_' || n, 1180, 'SUCCEEDED', starts
  FROM i WHERE NOT (n = 40 AND k = 4);
INSERT INTO credit_notes (id, tenant_id, credit_note_number, invoice_id, amount, tax_amount, total, reason, issued_on,
    ends_access, created_at)
  SELECT pg_temp.u(6, o, n), pg_temp.u(1, o, 0), 'CN-' || o, pg_temp.u(3, o, n), 100, 18, 118, 'Left', current_date, true,
         starts + interval '15 days' FROM i WHERE n = 40 AND k = 3;
INSERT INTO refunds (id, tenant_id, credit_note_id, provider, refund_reference, amount, status, refunded_on)
  SELECT pg_temp.u(7, o, n), pg_temp.u(1, o, 0), pg_temp.u(6, o, n), 'RAZORPAY', 'RF' || o, 118, 'SUCCEEDED', current_date
  FROM i WHERE n = 40 AND k = 3;
SQL
psql_in rehearsal -c "VACUUM ANALYZE"
# Orphans would make the rehearsal prove nothing, and replica mode does not look for them.
check "orders without an invoice" "$(psql_in rehearsal -c "SELECT count(*) FROM gateway_orders o WHERE NOT EXISTS (SELECT 1 FROM subscription_invoices i WHERE i.id = o.invoice_id AND i.tenant_id = o.tenant_id)")" 0
say "Database is $(psql_in rehearsal -c "SELECT pg_size_pretty(pg_database_size('rehearsal'))"), $(psql_in rehearsal -c "SELECT count(*) FROM subscription_invoices") invoices"
MONEY="SELECT count(*), sum(amount), sum(tax_amount), sum(total), sum(list_price), sum(proration_credit) FROM subscription_invoices"
PAID="SELECT count(*), sum(amount) FROM payment_transactions"
money_before=$(psql_in rehearsal -c "$MONEY" -c "$PAID")
checksum rehearsal > "$OUT/v84"

# 2. Backup and restore ---------------------------------------------------------------------------------------------
started=$(now)
docker exec "$C" pg_dump -U postgres -Fc -f /tmp/v84.dump rehearsal
say "Backup took $(since "$started")"
restore() {
  psql_in postgres -c "CREATE DATABASE $1 OWNER qualityos_migrator"
  docker exec "$C" pg_restore -U postgres -d "$1" --exit-on-error /tmp/v84.dump
  psql_in "$1" -c ANALYZE
}
started=$(now); restore copy; say "Restore took $(since "$started")"
checksum copy > "$OUT/copy"
check "restored copy is identical" "$(cmp -s "$OUT/v84" "$OUT/copy" && echo yes || echo no)" yes
check "tables not owned by the migrator in the copy" "$(psql_in copy -c "SELECT count(*) FROM pg_tables WHERE schemaname = 'public' AND tableowner <> 'qualityos_migrator'")" 0

# 3. A migration that fails -----------------------------------------------------------------------------------------
psql_in postgres -c "CREATE DATABASE broken TEMPLATE rehearsal OWNER qualityos_migrator"
migrate broken 84 85 quiet
checksum broken > "$OUT/before"
if { sql_of "$MIGRATIONS"/V86__*.sql broken; echo 'SELECT 1/0;'; } | as_migrator broken >/dev/null 2>&1; then
  check "a failing V86" succeeded failed
fi
checksum broken > "$OUT/after"
check "nothing of a failed V86 stays" "$(cmp -s "$OUT/before" "$OUT/after" && echo yes || echo no)" yes
psql_in postgres -c "DROP DATABASE broken"

# 4. Migrate --------------------------------------------------------------------------------------------------------
tenth=$((ORGS / 10))
migrate rehearsal 84 87
q() { psql_in rehearsal -c "$1"; }
check "money on invoices and payments" "$(psql_in rehearsal -c "$MONEY" -c "$PAID" | tr '\n' ' ')" "$(tr '\n' ' ' <<<"$money_before")"
check "plan changes credited exactly half the invoice" "$(q "SELECT count(*) FROM subscription_invoices WHERE credited_amount = 500 AND credited_at IS NOT NULL AND invoice_number LIKE '%-39'")" "$tenth"
check "plan changes without credit, closed at nothing" "$(q "SELECT count(*) FROM subscription_invoices WHERE credited_amount = 0 AND credited_at IS NOT NULL AND invoice_number LIKE '%-39'")" "$tenth"
check "access ended by a credit note, closed" "$(q "SELECT count(*) FROM subscription_invoices WHERE credited_amount = 0 AND credited_at IS NOT NULL AND invoice_number LIKE '%-40'")" "$tenth"
check "invoices touched by anything else" "$(q "SELECT count(*) FROM subscription_invoices WHERE credited_at IS NOT NULL")" $((3 * tenth))
check "orders given their payment" "$(q "SELECT count(*) FROM gateway_orders o JOIN payment_transactions t ON t.tenant_id = o.tenant_id AND t.invoice_id = o.invoice_id WHERE o.payment_id = t.provider_reference AND t.provider = 'RAZORPAY'")" $((40 * ORGS - 2 * tenth))
check "unapplied money on unpaid invoices, to be asked about" "$(q "SELECT count(*) FROM gateway_orders WHERE status = 'ACTIVE' AND gateway_order_id LIKE '%-40'")" "$tenth"
check "unapplied money on paid invoices, for review" "$(q "SELECT count(*) FROM gateway_orders WHERE status = 'NEEDS_REVIEW' AND gateway_order_id LIKE '%-40'")" "$tenth"
check "orders in any other state" "$(q "SELECT count(*) FROM gateway_orders WHERE status <> 'PAID'")" $((2 * tenth))
check "amounts guessed for payments in review" "$(q "SELECT count(*) FROM gateway_orders WHERE received_amount IS NOT NULL")" 0
check "blank legal names" "$(q "SELECT count(*) FROM tenants WHERE btrim(legal_name) = ''")" 0
check "legal names emptied" "$(q "SELECT count(*) FROM tenants WHERE legal_name IS NULL")" "$tenth"
check "issued invoices with a blank buyer, left as they were" "$(q "SELECT count(*) FROM subscription_invoices WHERE buyer_name = ''")" $((40 * tenth))
# Nine in ten pay 1,000 or 9,000 now. Those with invoice 40 unpaid are not under contract.
check "monthly contract value" "$(q "SELECT sum(monthly)::bigint FROM platform_contracts_at(now())")" $((2 * tenth * 9000 + 7 * tenth * 1000))
check "tables with row-level security not forced" "$(q "SELECT count(*) FROM pg_class WHERE relnamespace = 'public'::regnamespace AND relrowsecurity AND NOT relforcerowsecurity")" 0
check "rows the application sees without an organisation" "$(docker exec "$C" psql -U qualityos_app -d rehearsal -Atc "SELECT (SELECT count(*) FROM gateway_orders) + (SELECT count(*) FROM refunds) + (SELECT count(*) FROM subscription_invoices)")" 0
admin=$(q "INSERT INTO users (id, email, full_name, password_hash) VALUES (gen_random_uuid(), 'op@x.test', 'Op', 'x') RETURNING id")
q "INSERT INTO platform_admins (user_id, role) VALUES ('$admin', 'SUPER_ADMIN')" >/dev/null
started=$(now)
figures=$(docker exec -i "$C" psql -U qualityos_app -d rehearsal -Atq -v ON_ERROR_STOP=1 <<SQL
BEGIN;
SELECT set_config('app.user_id', '$admin', true) \g /dev/null
SELECT f ->> 'refunded', (f ->> 'collected')::numeric - (f ->> 'refunded')::numeric = (f ->> 'netCollected')::numeric
FROM platform_dashboard(now() - interval '30 days', now() + interval '1 day', 'Asia/Kolkata') f;
COMMIT;
SQL
)
check "dashboard, as the application: refunded, and net is gross less refunded (30 days, $(since "$started"))" "$figures" "$((118 * tenth)).00|t"

# 5. The copy ends the same -----------------------------------------------------------------------------------------
migrate copy 84 87 quiet
columns() { psql_in "$1" -c "SELECT sum(hashtextextended(concat_ws('|', id, status, payment_id, received_amount), 0)) FROM gateway_orders" \
  -c "SELECT sum(hashtextextended(concat_ws('|', id, quoted_at, credited_at, credited_amount, total), 0)) FROM subscription_invoices" \
  -c "SELECT sum(hashtextextended(concat_ws('|', id, legal_name), 0)) FROM tenants"; }
check "the restored copy migrated to the same values" "$(columns copy | sha1sum)" "$(columns rehearsal | sha1sum)"

# 6. Undo -----------------------------------------------------------------------------------------------------------
started=$(now); restore undone; say "Undoing the deployment by restoring the backup took $(since "$started")"
checksum undone > "$OUT/undone"
check "the undone database is as it was before" "$(cmp -s "$OUT/v84" "$OUT/undone" && echo yes || echo no)" yes

[[ $FAILED == 0 ]] && say "PASSED" || say "FAILED"
exit $FAILED
