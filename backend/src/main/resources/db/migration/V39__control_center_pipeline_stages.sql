-- Slice 4d-2: stages of one's own within the fixed statuses of sales opportunities and recruitment candidates.
--
-- The fixed statuses stay what the code and the database act on: discount approvals, offers, hiring. A stage is only a
-- named step within one open status. A record's stage always belongs to its current status, which the database checks
-- by key; when the status changes, the record goes to the first active stage of its new status, or to none.

CREATE TABLE control_center.pipeline_stages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    pipeline text NOT NULL,
    status text NOT NULL,
    name text NOT NULL,
    position integer NOT NULL,
    active boolean DEFAULT true NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_pipeline_stages_name CHECK (length(btrim(name)) BETWEEN 1 AND 60),
    CONSTRAINT ck_cc_pipeline_stages_status CHECK (
        (pipeline = 'OPPORTUNITY' AND status IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION'))
        OR (pipeline = 'CANDIDATE' AND status IN ('APPLIED', 'SCREENING', 'INTERVIEW', 'OFFER'))),
    -- What a record's stage is checked against, with its pipeline and status.
    CONSTRAINT uq_cc_pipeline_stages_key UNIQUE (pipeline, status, id)
);
CREATE UNIQUE INDEX uq_cc_pipeline_stages_name ON control_center.pipeline_stages (pipeline, status, lower(name));
ALTER TABLE control_center.pipeline_stages ENABLE ROW LEVEL SECURITY;

ALTER TABLE control_center.opportunities
    ADD COLUMN stage_pipeline text DEFAULT 'OPPORTUNITY' NOT NULL CHECK (stage_pipeline = 'OPPORTUNITY'),
    ADD COLUMN sub_stage_id uuid,
    ADD CONSTRAINT fk_cc_opportunities_sub_stage FOREIGN KEY (stage_pipeline, stage, sub_stage_id)
        REFERENCES control_center.pipeline_stages (pipeline, status, id);
CREATE INDEX ix_cc_opportunities_sub_stage ON control_center.opportunities (sub_stage_id);

ALTER TABLE control_center.candidates
    ADD COLUMN stage_pipeline text DEFAULT 'CANDIDATE' NOT NULL CHECK (stage_pipeline = 'CANDIDATE'),
    ADD COLUMN sub_stage_id uuid,
    ADD CONSTRAINT fk_cc_candidates_sub_stage FOREIGN KEY (stage_pipeline, stage, sub_stage_id)
        REFERENCES control_center.pipeline_stages (pipeline, status, id);
CREATE INDEX ix_cc_candidates_sub_stage ON control_center.candidates (sub_stage_id);

CREATE FUNCTION control_center.pipeline_first_stage(p_pipeline text, p_status text) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT id FROM control_center.pipeline_stages
    WHERE pipeline = p_pipeline AND status = p_status AND active ORDER BY position, id LIMIT 1;
$$;

-- A new record, or one whose status changes, takes the first active stage of its status; a stage set in the same change
-- is kept, and the key checks it.
CREATE FUNCTION control_center.pipeline_stage_follow() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.sub_stage_id IS NULL THEN
            NEW.sub_stage_id := control_center.pipeline_first_stage(NEW.stage_pipeline, NEW.stage);
        END IF;
    ELSIF NEW.stage IS DISTINCT FROM OLD.stage AND NEW.sub_stage_id IS NOT DISTINCT FROM OLD.sub_stage_id THEN
        NEW.sub_stage_id := control_center.pipeline_first_stage(NEW.stage_pipeline, NEW.stage);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_opportunities_sub_stage BEFORE INSERT OR UPDATE ON control_center.opportunities
    FOR EACH ROW EXECUTE FUNCTION control_center.pipeline_stage_follow();
CREATE TRIGGER trg_candidates_sub_stage BEFORE INSERT OR UPDATE ON control_center.candidates
    FOR EACH ROW EXECUTE FUNCTION control_center.pipeline_stage_follow();

-- Who manages a pipeline's stages.
CREATE FUNCTION control_center.pipeline_manager(p_pipeline text) RETURNS text
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT CASE p_pipeline WHEN 'OPPORTUNITY' THEN 'CC_SALES_MANAGE' WHEN 'CANDIDATE' THEN 'CC_RECRUIT_SETTINGS' END $$;

CREATE FUNCTION control_center.pipeline_stage_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('pipeline', pipeline, 'status', status, 'name', name, 'position', position, 'active', active)
    FROM control_center.pipeline_stages WHERE id = p_id;
$$;

-- Records of a pipeline in a stage, and in its status with no stage. Moves them to another stage, keeping their status.
CREATE FUNCTION control_center.pipeline_restage(p_pipeline text, p_status text, p_from uuid, p_to uuid) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF p_pipeline = 'OPPORTUNITY' THEN
        UPDATE control_center.opportunities SET sub_stage_id = p_to, version = version + 1, updated_at = now()
        WHERE stage = p_status AND sub_stage_id IS NOT DISTINCT FROM p_from AND closed_at IS NULL;
    ELSE
        UPDATE control_center.candidates SET sub_stage_id = p_to, version = version + 1, updated_at = now()
        WHERE stage = p_status AND sub_stage_id IS NOT DISTINCT FROM p_from AND closed_at IS NULL;
    END IF;
END;
$$;

CREATE FUNCTION control_center.pipeline_stage_list(p_pipeline text) RETURNS TABLE(id uuid, pipeline text, status text,
        name text, stage_position integer, active boolean, version bigint, records bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT s.id, s.pipeline, s.status, s.name, s.position, s.active, s.version,
           CASE s.pipeline WHEN 'OPPORTUNITY' THEN (SELECT count(*) FROM control_center.opportunities o WHERE o.sub_stage_id = s.id)
                           ELSE (SELECT count(*) FROM control_center.candidates c WHERE c.sub_stage_id = s.id) END
    FROM control_center.pipeline_stages s
    WHERE s.pipeline = p_pipeline
    ORDER BY s.status, s.position, s.id;
END;
$$;

-- Adds (p_id null) or changes a stage: its name, place among its status's stages (1 first) and whether it is used.
-- Switching one off moves its records to the first other active stage of the status, or to none; the first active
-- stage of a status takes the status's records that have none.
CREATE FUNCTION control_center.pipeline_stage_save(p_id uuid, p_version bigint, p_pipeline text, p_status text,
        p_name text, p_position integer, p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    stage control_center.pipeline_stages%ROWTYPE;
    previous jsonb;
    ordered uuid[];
BEGIN
    IF p_pipeline NOT IN ('OPPORTUNITY', 'CANDIDATE') THEN
        RETURN 'PIPELINE';
    END IF;
    PERFORM control_center.require(control_center.pipeline_manager(p_pipeline));
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 60 THEN
        RETURN 'NAME';
    END IF;
    IF p_id IS NULL THEN
        IF NOT ((p_pipeline = 'OPPORTUNITY' AND p_status IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION'))
                OR (p_pipeline = 'CANDIDATE' AND p_status IN ('APPLIED', 'SCREENING', 'INTERVIEW', 'OFFER'))) THEN
            RETURN 'STATUS';
        END IF;
        IF (SELECT count(*) FROM control_center.pipeline_stages WHERE pipeline = p_pipeline AND status = p_status) >= 10 THEN
            RETURN 'TOO_MANY';
        END IF;
    ELSE
        SELECT * INTO stage FROM control_center.pipeline_stages WHERE id = p_id AND pipeline = p_pipeline FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF stage.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        p_status := stage.status;
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.pipeline_stages
               WHERE pipeline = p_pipeline AND status = p_status AND lower(name) = lower(btrim(p_name))
                 AND id IS DISTINCT FROM p_id) THEN
        RETURN 'DUPLICATE';
    END IF;
    -- Every stage of the status is locked, so that two changes to one status are taken one after the other.
    PERFORM 1 FROM control_center.pipeline_stages WHERE pipeline = p_pipeline AND status = p_status FOR UPDATE;

    IF p_id IS NULL THEN
        INSERT INTO control_center.pipeline_stages (pipeline, status, name, position, active)
        VALUES (p_pipeline, p_status, btrim(p_name), 0, true) RETURNING * INTO stage;
    ELSE
        previous := control_center.pipeline_stage_state(p_id);
        UPDATE control_center.pipeline_stages SET name = btrim(p_name), active = COALESCE(p_active, active),
            version = version + 1, updated_at = now()
        WHERE id = p_id RETURNING * INTO stage;
    END IF;

    -- Its place: the others keep their order around it.
    ordered := ARRAY(SELECT s.id FROM control_center.pipeline_stages s
                     WHERE s.pipeline = p_pipeline AND s.status = p_status AND s.id <> stage.id
                     ORDER BY s.position, s.created_at, s.id);
    ordered := ordered[1:LEAST(GREATEST(COALESCE(p_position, cardinality(ordered) + 1), 1), cardinality(ordered) + 1) - 1]
               || stage.id
               || ordered[LEAST(GREATEST(COALESCE(p_position, cardinality(ordered) + 1), 1), cardinality(ordered) + 1):];
    UPDATE control_center.pipeline_stages s SET position = o.n
    FROM unnest(ordered) WITH ORDINALITY o(id, n) WHERE s.id = o.id AND s.position <> o.n;

    IF NOT stage.active THEN
        PERFORM control_center.pipeline_restage(p_pipeline, p_status, stage.id,
            control_center.pipeline_first_stage(p_pipeline, p_status));
    END IF;
    PERFORM control_center.pipeline_restage(p_pipeline, p_status, NULL, control_center.pipeline_first_stage(p_pipeline, p_status));

    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'PIPELINE_STAGE_CREATED' ELSE 'PIPELINE_STAGE_CHANGED' END,
        'PipelineStage', stage.id::text, previous, control_center.pipeline_stage_state(stage.id), p_reason, p_ip, p_correlation);
    RETURN stage.id::text;
END;
$$;

-- Removes a stage no record is in; one in use is switched off instead.
CREATE FUNCTION control_center.pipeline_stage_delete(p_id uuid, p_version bigint, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    stage control_center.pipeline_stages%ROWTYPE;
    previous jsonb;
BEGIN
    SELECT * INTO stage FROM control_center.pipeline_stages WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    PERFORM control_center.require(control_center.pipeline_manager(stage.pipeline));
    IF stage.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.opportunities WHERE sub_stage_id = p_id)
       OR EXISTS (SELECT 1 FROM control_center.candidates WHERE sub_stage_id = p_id) THEN
        RETURN 'STAGE_IN_USE';
    END IF;
    previous := control_center.pipeline_stage_state(p_id);
    DELETE FROM control_center.pipeline_stages WHERE id = p_id;
    PERFORM control_center.record_event('PIPELINE_STAGE_DELETED', 'PipelineStage', p_id::text, previous, '{}'::jsonb, p_reason,
        p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- A record's place: its status, its stage and the stages it could be in, for whoever reads the record.
CREATE FUNCTION control_center.pipeline_record(p_pipeline text, p_id uuid) RETURNS TABLE(status text, stage_id uuid,
        stage_name text, version bigint, open boolean, choices jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    IF p_pipeline = 'OPPORTUNITY' THEN
        RETURN QUERY
        SELECT o.stage, o.sub_stage_id, s.name, o.version, o.closed_at IS NULL,
               (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', c.id, 'name', c.name) ORDER BY c.position), '[]')
                FROM control_center.pipeline_stages c
                WHERE c.pipeline = 'OPPORTUNITY' AND c.status = o.stage AND c.active)
        FROM control_center.opportunities o LEFT JOIN control_center.pipeline_stages s ON s.id = o.sub_stage_id
        WHERE o.id = p_id AND control_center.sales_sees(o.owner_id);
    ELSIF p_pipeline = 'CANDIDATE' THEN
        RETURN QUERY
        SELECT k.stage, k.sub_stage_id, s.name, k.version, k.closed_at IS NULL,
               (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', c.id, 'name', c.name) ORDER BY c.position), '[]')
                FROM control_center.pipeline_stages c
                WHERE c.pipeline = 'CANDIDATE' AND c.status = k.stage AND c.active)
        FROM control_center.candidates k LEFT JOIN control_center.pipeline_stages s ON s.id = k.sub_stage_id
        WHERE k.id = p_id AND control_center.candidate_readable(k.id);
    END IF;
END;
$$;

-- The open records of a pipeline the caller reads, for a board: deals of theirs, or all they see (p_view ALL); an
-- opening's candidates, or every candidate they read.
CREATE FUNCTION control_center.pipeline_board(p_pipeline text, p_view text, p_opening uuid, p_limit integer)
    RETURNS TABLE(id uuid, number text, title text, detail text, status text, stage_id uuid, value numeric,
                  owner_name text, since timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    IF p_pipeline = 'OPPORTUNITY' THEN
        IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')) THEN
            PERFORM control_center.require('CC_SALES_WORK');
        END IF;
        RETURN QUERY
        SELECT o.id, o.number, o.name, o.company, o.stage, o.sub_stage_id, o.value,
               control_center.employee_name(o.owner_id), o.updated_at, o.version, count(*) OVER ()
        FROM control_center.opportunities o
        WHERE o.closed_at IS NULL AND control_center.sales_sees(o.owner_id)
          AND (COALESCE(p_view, 'MINE') <> 'MINE' OR o.owner_id = control_center.my_employee())
        ORDER BY o.expected_close_on NULLS LAST, o.updated_at DESC, o.id
        LIMIT p_limit;
    ELSIF p_pipeline = 'CANDIDATE' THEN
        PERFORM control_center.require_employee();
        RETURN QUERY
        SELECT k.id, k.number, k.full_name, o.title, k.stage, k.sub_stage_id, NULL::numeric, NULL::text,
               k.stage_changed_at, k.version, count(*) OVER ()
        FROM control_center.candidates k JOIN control_center.openings o ON o.id = k.opening_id
        WHERE k.closed_at IS NULL AND control_center.candidate_readable(k.id)
          AND (p_opening IS NULL OR k.opening_id = p_opening)
        ORDER BY k.stage_changed_at DESC, k.id
        LIMIT p_limit;
    END IF;
END;
$$;

-- Puts an open record in a status and, if given, one of that status's stages. A change of status goes through the
-- record's own rules (an opportunity between its open stages; a candidate as candidate_move allows), so nothing
-- reaches a status here that it could not otherwise.
CREATE FUNCTION control_center.pipeline_place(p_pipeline text, p_id uuid, p_version bigint, p_status text, p_stage uuid)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    deal control_center.opportunities%ROWTYPE;
    candidate control_center.candidates%ROWTYPE;
    current_status text;
    current_stage uuid;
    outcome text;
    stage_name text;
BEGIN
    IF p_pipeline = 'OPPORTUNITY' THEN
        PERFORM control_center.require('CC_SALES_WORK');
        SELECT * INTO deal FROM control_center.opportunities WHERE id = p_id FOR UPDATE;
        IF NOT FOUND OR NOT control_center.sales_sees(deal.owner_id) THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF NOT control_center.sales_works(deal.owner_id) THEN
            RETURN 'READ_ONLY';
        END IF;
        IF deal.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        IF deal.closed_at IS NOT NULL THEN
            RETURN 'CLOSED_DEAL';
        END IF;
        current_status := deal.stage;
    ELSIF p_pipeline = 'CANDIDATE' THEN
        PERFORM control_center.require('CC_RECRUIT_WORK');
        SELECT * INTO candidate FROM control_center.candidates WHERE id = p_id FOR UPDATE;
        IF NOT FOUND OR NOT control_center.candidate_readable(p_id) THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF candidate.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        IF candidate.closed_at IS NOT NULL THEN
            RETURN 'CLOSED';
        END IF;
        current_status := candidate.stage;
    ELSE
        RETURN 'PIPELINE';
    END IF;
    IF p_stage IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.pipeline_stages
                                           WHERE id = p_stage AND pipeline = p_pipeline AND status = p_status AND active) THEN
        RETURN 'SUB_STAGE';
    END IF;

    IF p_status IS DISTINCT FROM current_status THEN
        IF p_pipeline = 'OPPORTUNITY' THEN
            IF p_status NOT IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION') THEN
                RETURN 'STAGE';
            END IF;
            outcome := control_center.opportunity_change(p_id, p_version, deal.name, deal.value, deal.expected_close_on,
                deal.organisation_id, p_status, NULL);
        ELSE
            outcome := control_center.candidate_move(p_id, p_version, p_status, NULL);
        END IF;
        IF outcome <> 'OK' THEN
            RETURN outcome;
        END IF;
    END IF;

    IF p_stage IS NOT NULL THEN
        IF p_pipeline = 'OPPORTUNITY' THEN
            SELECT sub_stage_id INTO current_stage FROM control_center.opportunities WHERE id = p_id;
        ELSE
            SELECT sub_stage_id INTO current_stage FROM control_center.candidates WHERE id = p_id;
        END IF;
        IF current_stage IS DISTINCT FROM p_stage THEN
            SELECT name INTO stage_name FROM control_center.pipeline_stages WHERE id = p_stage;
            IF p_pipeline = 'OPPORTUNITY' THEN
                UPDATE control_center.opportunities SET sub_stage_id = p_stage, version = version + 1, updated_at = now()
                WHERE id = p_id;
                INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
                VALUES (p_id, 'STAGE', 'Step: ' || stage_name, control_center.my_employee());
            ELSE
                UPDATE control_center.candidates SET sub_stage_id = p_stage, version = version + 1, updated_at = now()
                WHERE id = p_id;
                PERFORM control_center.candidate_note(p_id, 'Step: ' || stage_name, control_center.my_employee());
            END IF;
        END IF;
    END IF;
    RETURN 'OK';
END;
$$;

UPDATE control_center.permissions SET description = 'Change how long candidates not hired are kept, and the hiring stages'
WHERE code = 'CC_RECRUIT_SETTINGS';

-- Sales dataset: the step within the stage.
UPDATE control_center.dataset_columns SET position = position + 1
WHERE dataset_code = 'SALES' AND position > (SELECT position FROM control_center.dataset_columns
                                             WHERE dataset_code = 'SALES' AND name = 'stage');
INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position)
SELECT 'SALES', 'subStage', 'Step', 'TEXT', 'The step of its stage it is at, for an open deal whose stage has steps',
       position + 1
FROM control_center.dataset_columns WHERE dataset_code = 'SALES' AND name = 'stage';

CREATE OR REPLACE FUNCTION control_center.ds_sales(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'opportunity', o.number, 'month', to_char(o.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'company', o.company, 'organisation', t.name, 'source', l.source, 'stage', o.stage, 'subStage', ps.name,
        'won', o.stage = 'WON', 'value', o.value,
        'weightedValue', CASE o.stage WHEN 'WON' THEN o.value WHEN 'LOST' THEN 0
            ELSE round(o.value * COALESCE(w.weight_percent, 0) / 100, 2) END,
        'expectedCloseMonth', to_char(o.expected_close_on, 'YYYY-MM'),
        'closedMonth', to_char(o.closed_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'daysToClose', CASE WHEN o.closed_at IS NOT NULL
            THEN (o.closed_at AT TIME ZONE 'Asia/Kolkata')::date - (o.created_at AT TIME ZONE 'Asia/Kolkata')::date END,
        'lostReason', o.lost_reason,
        'proposals', (SELECT count(*) FROM control_center.proposals p WHERE p.opportunity_id = o.id),
        'bestDiscountPercent', (SELECT max(p.discount_percent) FROM control_center.proposals p WHERE p.opportunity_id = o.id),
        '_org', o.organisation_id)
    FROM control_center.opportunities o
    LEFT JOIN control_center.leads l ON l.id = o.lead_id
    LEFT JOIN tenants t ON t.id = o.organisation_id
    LEFT JOIN control_center.sales_stage_weights w ON w.stage = o.stage
    LEFT JOIN control_center.pipeline_stages ps ON ps.id = o.sub_stage_id
    WHERE (o.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY o.created_at;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.pipeline_stage_list(text),
    control_center.pipeline_stage_save(uuid, bigint, text, text, text, integer, boolean, text, text, text),
    control_center.pipeline_stage_delete(uuid, bigint, text, text, text),
    control_center.pipeline_record(text, uuid),
    control_center.pipeline_board(text, text, uuid, integer),
    control_center.pipeline_place(text, uuid, bigint, text, uuid)
TO ${approle};
