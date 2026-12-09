-- The same figure is the same wherever it is shown (audit of 7 December 2026, step 4). AnalyticsReconciliationIT
-- compares them.
--
-- 1. The Customers dataset put payments, and organisations' sign-ups, in the month of the database session's time zone.
--    The servers run in UTC, so a payment between midnight and 05:30 India time on the 1st fell in the month before,
--    and the dataset disagreed with the dashboard. Its months are now India's, like every other figure's.
-- 2. The dashboard's churn rate counted every subscription cancelled in the period, trials that never paid included,
--    against those paying when it began; a cancelled trial could make it 100% with nobody lost. It now counts only
--    those that were paying when the period began, as its definition says.
-- 3. ARR was twelve times the unrounded MRR, so it could differ by a few paise from twelve times the MRR shown beside
--    it. It is now twelve times the MRR shown.
--
-- Each function is changed where it stands now, as earlier migrations left it (V19 rewrote their permission checks in
-- place), and the migration stops if a change does not apply exactly once.

DO $migration$
DECLARE
    change record;
    definition text;
BEGIN
    FOR change IN SELECT * FROM (VALUES
        ('control_center.ds_customers(date,date)',
         'JOIN tenants t ON t.created_at < m.ends',
         'JOIN tenants t ON t.created_at < m.ends::timestamp AT TIME ZONE ''Asia/Kolkata'''),
        ('control_center.ds_customers(date,date)',
         'x.occurred_at >= m.starts AND x.occurred_at < m.ends',
         'x.occurred_at >= m.starts::timestamp AT TIME ZONE ''Asia/Kolkata'' AND x.occurred_at < m.ends::timestamp AT TIME ZONE ''Asia/Kolkata'''),
        ('platform_dashboard(timestamp with time zone,timestamp with time zone,text)',
         'SELECT count(*) INTO cancelled FROM subscriptions WHERE cancelled_at >= p_start AND cancelled_at < p_end;',
         'SELECT count(*) INTO cancelled FROM platform_contracts_at(p_start) c JOIN subscriptions s ON s.tenant_id = c.tenant_id WHERE s.cancelled_at >= p_start AND s.cancelled_at < p_end;'),
        ('platform_dashboard(timestamp with time zone,timestamp with time zone,text)',
         '''arr'', round(mrr * 12, 2)',
         '''arr'', round(mrr, 2) * 12'),
        ('platform_analytics(timestamp with time zone,timestamp with time zone,text)',
         '''arr'', (SELECT COALESCE(round(sum(monthly) * 12, 2), 0) FROM closed)',
         '''arr'', (SELECT COALESCE(round(sum(monthly), 2) * 12, 0) FROM closed)')
    ) AS listed (fn, was, becomes) LOOP
        definition := pg_get_functiondef(change.fn::regprocedure);
        IF (length(definition) - length(replace(definition, change.was, ''))) / length(change.was) <> 1 THEN
            RAISE EXCEPTION '% does not contain exactly one: %', change.fn, change.was;
        END IF;
        EXECUTE replace(definition, change.was, change.becomes);
    END LOOP;
END;
$migration$;
