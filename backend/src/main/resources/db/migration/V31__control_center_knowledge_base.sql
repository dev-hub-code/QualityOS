-- Knowledge base. See docs/CONTROL_CENTER_PLAN.md, slice 3a-2.
--
-- Support writes articles for itself or for customers. Whoever works on tickets writes a draft; a Senior Support Engineer
-- or the Support Manager publishes it, never one they wrote. Changing a published article makes a new draft, and the
-- published version stays until the change is published. Every version is kept. Support links articles to tickets and
-- is offered those of the ticket's category; customers read the published customer articles in the app. Each published
-- article has an owner and is due for review some months after it was published or last reviewed; a daily job tells the
-- owner once when it falls due.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_KB_PUBLISH', 'Support', 'Publish, retire and look after knowledge base articles', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_KB_PUBLISH' FROM control_center.roles r WHERE r.code IN ('SENIOR_SUPPORT_ENGINEER', 'SUPPORT_MANAGER')
ON CONFLICT DO NOTHING;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('KB_REVIEW_REQUESTED', 'An article waits to be published', 'Someone asks for a knowledge base article to be published.', 22),
    ('KB_DECIDED', 'My article is published or returned', 'A knowledge base article you wrote is published, or returned with a note.', 23),
    ('KB_REVIEW_DUE', 'An article I own is due for review', 'A knowledge base article you own is due to be checked it is still right.', 24);

CREATE SEQUENCE control_center.kb_article_numbers;

CREATE TABLE control_center.kb_articles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'KB-' || lpad(nextval('control_center.kb_article_numbers')::text, 6, '0'),
    owner_id uuid REFERENCES control_center.employees (id),
    review_months integer DEFAULT 6 NOT NULL,
    review_due_on date,
    review_noticed_at timestamp with time zone,
    retired_at timestamp with time zone,
    retired_note text,
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_kb_articles_review CHECK (review_months BETWEEN 1 AND 24),
    CONSTRAINT ck_cc_kb_articles_retired CHECK (retired_at IS NULL OR retired_note IS NOT NULL)
);
CREATE INDEX ix_cc_kb_articles_owner ON control_center.kb_articles (owner_id);
CREATE INDEX ix_cc_kb_articles_created_by ON control_center.kb_articles (created_by);
CREATE INDEX ix_cc_kb_articles_due ON control_center.kb_articles (review_due_on) WHERE retired_at IS NULL;
ALTER TABLE control_center.kb_articles ENABLE ROW LEVEL SECURITY;

-- Every version of every article. At most one is published and at most one is being worked on.
CREATE TABLE control_center.kb_versions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    article_id uuid NOT NULL REFERENCES control_center.kb_articles (id),
    revision integer NOT NULL,
    title text NOT NULL,
    summary text,
    body text NOT NULL,
    audience text NOT NULL,
    category text NOT NULL REFERENCES control_center.ticket_categories (code),
    status text DEFAULT 'DRAFT' NOT NULL,
    started_by uuid NOT NULL REFERENCES control_center.employees (id),
    edited_by uuid NOT NULL REFERENCES control_center.employees (id),
    submitted_at timestamp with time zone,
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    decision_note text,
    published_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT uq_cc_kb_versions_revision UNIQUE (article_id, revision),
    CONSTRAINT ck_cc_kb_versions_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_kb_versions_summary CHECK (length(summary) <= 500),
    CONSTRAINT ck_cc_kb_versions_body CHECK (length(btrim(body)) BETWEEN 1 AND 50000),
    CONSTRAINT ck_cc_kb_versions_audience CHECK (audience IN ('INTERNAL', 'CUSTOMER')),
    CONSTRAINT ck_cc_kb_versions_status CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED', 'SUPERSEDED', 'DISCARDED')),
    CONSTRAINT ck_cc_kb_versions_published CHECK (status NOT IN ('PUBLISHED', 'SUPERSEDED')
                                                  OR (published_at IS NOT NULL AND decided_by IS NOT NULL)),
    -- Nobody publishes what they wrote, whoever writes to the database.
    CONSTRAINT ck_cc_kb_versions_not_own CHECK (decided_by IS NULL OR status NOT IN ('PUBLISHED', 'SUPERSEDED')
                                                OR (decided_by <> started_by AND decided_by <> edited_by))
);
CREATE UNIQUE INDEX uq_cc_kb_versions_published ON control_center.kb_versions (article_id) WHERE status = 'PUBLISHED';
CREATE UNIQUE INDEX uq_cc_kb_versions_working ON control_center.kb_versions (article_id)
    WHERE status IN ('DRAFT', 'IN_REVIEW');
CREATE INDEX ix_cc_kb_versions_status ON control_center.kb_versions (status, audience, category);
CREATE INDEX ix_cc_kb_versions_category ON control_center.kb_versions (category);
CREATE INDEX ix_cc_kb_versions_started_by ON control_center.kb_versions (started_by);
CREATE INDEX ix_cc_kb_versions_edited_by ON control_center.kb_versions (edited_by);
CREATE INDEX ix_cc_kb_versions_decided_by ON control_center.kb_versions (decided_by);
ALTER TABLE control_center.kb_versions ENABLE ROW LEVEL SECURITY;

CREATE TABLE control_center.kb_ticket_links (
    ticket_id uuid NOT NULL REFERENCES public.support_tickets (id) ON DELETE CASCADE,
    article_id uuid NOT NULL REFERENCES control_center.kb_articles (id),
    linked_by uuid NOT NULL REFERENCES control_center.employees (id),
    linked_at timestamp with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (ticket_id, article_id)
);
CREATE INDEX ix_cc_kb_ticket_links_article ON control_center.kb_ticket_links (article_id);
CREATE INDEX ix_cc_kb_ticket_links_linked_by ON control_center.kb_ticket_links (linked_by);
ALTER TABLE control_center.kb_ticket_links ENABLE ROW LEVEL SECURITY;

-- Helpers ------------------------------------------------------------------------------------------------------------------

-- Who reads the knowledge base in the Control Center: everyone in support.
CREATE FUNCTION control_center.kb_reads() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.allowed('PLATFORM_SUPPORT_VIEW') OR control_center.allowed('PLATFORM_SUPPORT_WORK')
        OR control_center.allowed('CC_KB_PUBLISH');
$$;

CREATE FUNCTION control_center.kb_rows() RETURNS TABLE(id uuid, number text, title text, summary text, body text,
        audience text, category text, category_name text, status text, revision integer, published_at timestamp with time zone,
        working_status text, working_revision integer, owner_id uuid, owner_name text, review_months integer,
        review_due_on date, retired_at timestamp with time zone, retired_note text, tickets bigint,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, owned boolean)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    -- Title and text are the published version's; an article never published shows its draft.
    SELECT a.id, a.number, COALESCE(p.title, w.title), COALESCE(p.summary, w.summary), COALESCE(p.body, w.body),
           COALESCE(p.audience, w.audience), COALESCE(p.category, w.category), c.name,
           CASE WHEN a.retired_at IS NOT NULL THEN 'RETIRED' WHEN p.id IS NOT NULL THEN 'PUBLISHED' ELSE 'UNPUBLISHED' END,
           p.revision, p.published_at, w.status, w.revision, a.owner_id, control_center.employee_name(a.owner_id),
           a.review_months, a.review_due_on, a.retired_at, a.retired_note,
           (SELECT count(*) FROM control_center.kb_ticket_links l WHERE l.article_id = a.id),
           a.created_at, a.updated_at, a.version, a.owner_id = control_center.my_employee()
    FROM control_center.kb_articles a
    LEFT JOIN control_center.kb_versions p ON p.article_id = a.id AND p.status = 'PUBLISHED'
    LEFT JOIN control_center.kb_versions w ON w.article_id = a.id AND w.status IN ('DRAFT', 'IN_REVIEW')
    LEFT JOIN control_center.ticket_categories c ON c.code = COALESCE(p.category, w.category);
$$;

CREATE FUNCTION control_center.kb_touch(p_article uuid) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    UPDATE control_center.kb_articles SET version = version + 1, updated_at = now() WHERE id = p_article;
$$;

-- Reading -------------------------------------------------------------------------------------------------------------------

-- PUBLISHED: live articles. WORKING: drafts and those waiting to be published. REVIEW: waiting to be published.
-- DUE: published and due for review. ALL: everything, retired too.
CREATE FUNCTION control_center.kb_page(p_view text, p_audience text, p_category text, p_search text, p_limit integer,
        p_offset integer) RETURNS TABLE(id uuid, number text, title text, summary text, body text, audience text,
        category text, category_name text, status text, revision integer, published_at timestamp with time zone,
        working_status text, working_revision integer, owner_id uuid, owner_name text, review_months integer,
        review_due_on date, retired_at timestamp with time zone, retired_note text, tickets bigint,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, owned boolean,
        total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
    today date := control_center.hr_today();
BEGIN
    IF NOT control_center.kb_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.kb_rows() r
    WHERE CASE COALESCE(p_view, 'PUBLISHED')
              WHEN 'PUBLISHED' THEN r.status = 'PUBLISHED'
              WHEN 'WORKING' THEN r.working_status IS NOT NULL AND r.retired_at IS NULL
              WHEN 'REVIEW' THEN r.working_status = 'IN_REVIEW' AND r.retired_at IS NULL
              WHEN 'DUE' THEN r.status = 'PUBLISHED' AND r.review_due_on <= today
              ELSE true END
      AND (p_audience IS NULL OR r.audience = p_audience)
      AND (p_category IS NULL OR r.category = p_category)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.title)) > 0
           OR position(needle IN lower(COALESCE(r.summary, ''))) > 0 OR position(needle IN lower(r.body)) > 0)
    ORDER BY position(COALESCE(needle, '') IN lower(r.title)) = 0, r.title, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.kb_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, summary text, body text,
        audience text, category text, category_name text, status text, revision integer, published_at timestamp with time zone,
        working_status text, working_revision integer, owner_id uuid, owner_name text, review_months integer,
        review_due_on date, retired_at timestamp with time zone, retired_note text, tickets bigint,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, owned boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.kb_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT r.* FROM control_center.kb_rows() r WHERE r.id = p_id;
END;
$$;

-- Every version, latest first, with who wrote and who decided it. Whether the caller may publish it is answered too.
CREATE FUNCTION control_center.kb_versions_of(p_article uuid) RETURNS TABLE(id uuid, revision integer, title text,
        summary text, body text, audience text, category text, status text, started_by text, edited_by text,
        submitted_at timestamp with time zone, decided_by text, decided_at timestamp with time zone, decision_note text,
        published_at timestamp with time zone, updated_at timestamp with time zone, version bigint, mine boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
BEGIN
    IF NOT control_center.kb_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT v.id, v.revision, v.title, v.summary, v.body, v.audience, v.category, v.status,
           control_center.employee_name(v.started_by), control_center.employee_name(v.edited_by), v.submitted_at,
           control_center.employee_name(v.decided_by), v.decided_at, v.decision_note, v.published_at, v.updated_at,
           v.version, me IN (v.started_by, v.edited_by)
    FROM control_center.kb_versions v WHERE v.article_id = p_article AND v.status <> 'DISCARDED'
    ORDER BY v.revision DESC;
END;
$$;

-- Writing --------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.kb_check(p_title text, p_summary text, p_body text, p_audience text, p_category text)
        RETURNS text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF p_title IS NULL OR length(btrim(p_title)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'TITLE';
    END IF;
    IF length(p_summary) > 500 THEN
        RETURN 'SUMMARY';
    END IF;
    IF p_body IS NULL OR length(btrim(p_body)) NOT BETWEEN 1 AND 50000 THEN
        RETURN 'BODY';
    END IF;
    IF p_audience NOT IN ('INTERNAL', 'CUSTOMER') THEN
        RETURN 'AUDIENCE';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.ticket_categories WHERE code = p_category) THEN
        RETURN 'CATEGORY';
    END IF;
    RETURN NULL;
END;
$$;

-- A new article, as a draft. Answers its id.
CREATE FUNCTION control_center.kb_create(p_title text, p_summary text, p_body text, p_audience text, p_category text)
        RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    refusal text;
    article uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    refusal := control_center.kb_check(p_title, p_summary, p_body, p_audience, p_category);
    IF refusal IS NOT NULL THEN
        RETURN refusal;
    END IF;
    INSERT INTO control_center.kb_articles (created_by) VALUES (me) RETURNING id INTO article;
    INSERT INTO control_center.kb_versions (article_id, revision, title, summary, body, audience, category, started_by,
                                            edited_by)
    VALUES (article, 1, btrim(p_title), NULLIF(btrim(p_summary), ''), btrim(p_body), p_audience, p_category, me, me);
    RETURN article::text;
END;
$$;

-- Saves the draft, starting one from the published version when there is none. A draft waiting to be published goes back
-- to being a draft when it changes.
CREATE FUNCTION control_center.kb_draft_save(p_article uuid, p_version bigint, p_title text, p_summary text, p_body text,
        p_audience text, p_category text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    article control_center.kb_articles%ROWTYPE;
    refusal text;
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF article.retired_at IS NOT NULL THEN
        RETURN 'RETIRED';
    END IF;
    refusal := control_center.kb_check(p_title, p_summary, p_body, p_audience, p_category);
    IF refusal IS NOT NULL THEN
        RETURN refusal;
    END IF;
    UPDATE control_center.kb_versions SET title = btrim(p_title), summary = NULLIF(btrim(p_summary), ''),
        body = btrim(p_body), audience = p_audience, category = p_category, status = 'DRAFT', submitted_at = NULL,
        edited_by = me, updated_at = now(), version = version + 1
    WHERE article_id = p_article AND status IN ('DRAFT', 'IN_REVIEW');
    IF NOT FOUND THEN
        INSERT INTO control_center.kb_versions (article_id, revision, title, summary, body, audience, category,
                                                started_by, edited_by)
        VALUES (p_article, (SELECT max(revision) + 1 FROM control_center.kb_versions WHERE article_id = p_article),
                btrim(p_title), NULLIF(btrim(p_summary), ''), btrim(p_body), p_audience, p_category, me, me);
    END IF;
    PERFORM control_center.kb_touch(p_article);
    RETURN 'OK';
END;
$$;

-- Asks for the draft to be published. Everyone who may publish is told, except whoever wrote it.
CREATE FUNCTION control_center.kb_submit(p_article uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    article control_center.kb_articles%ROWTYPE;
    draft control_center.kb_versions%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    SELECT * INTO draft FROM control_center.kb_versions WHERE article_id = p_article AND status = 'DRAFT';
    IF NOT FOUND THEN
        RETURN 'NO_DRAFT';
    END IF;
    UPDATE control_center.kb_versions SET status = 'IN_REVIEW', submitted_at = now(), decision_note = NULL,
        updated_at = now(), version = version + 1
    WHERE id = draft.id;
    PERFORM control_center.kb_touch(p_article);
    PERFORM control_center.notify(
        ARRAY(SELECT h FROM unnest(COALESCE(control_center.holders_of('CC_KB_PUBLISH'), '{}')) h
              WHERE h NOT IN (draft.started_by, draft.edited_by)), me, 'KB_REVIEW_REQUESTED',
        article.number || ' waits to be published: ' || draft.title, COALESCE(draft.summary, left(draft.body, 300)),
        '/platform/knowledge-base/' || p_article);
    RETURN 'OK';
END;
$$;

-- Throws the working draft away. An article never published goes with it.
CREATE FUNCTION control_center.kb_discard(p_article uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    article control_center.kb_articles%ROWTYPE;
BEGIN
    PERFORM control_center.require_employee();
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    UPDATE control_center.kb_versions SET status = 'DISCARDED', updated_at = now(), version = version + 1
    WHERE article_id = p_article AND status IN ('DRAFT', 'IN_REVIEW');
    IF NOT FOUND THEN
        RETURN 'NO_DRAFT';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.kb_versions WHERE article_id = p_article AND status <> 'DISCARDED') THEN
        DELETE FROM control_center.kb_ticket_links WHERE article_id = p_article;
        DELETE FROM control_center.kb_versions WHERE article_id = p_article;
        DELETE FROM control_center.kb_articles WHERE id = p_article;
        RETURN 'GONE';
    END IF;
    PERFORM control_center.kb_touch(p_article);
    RETURN 'OK';
END;
$$;

-- Publishing -------------------------------------------------------------------------------------------------------------

-- PUBLISH replaces the published version and starts the review clock; RETURN sends the draft back with a note.
CREATE FUNCTION control_center.kb_decide(p_article uuid, p_version bigint, p_decision text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    article control_center.kb_articles%ROWTYPE;
    draft control_center.kb_versions%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_KB_PUBLISH');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    SELECT * INTO draft FROM control_center.kb_versions WHERE article_id = p_article AND status = 'IN_REVIEW';
    IF NOT FOUND THEN
        RETURN 'NOT_SUBMITTED';
    END IF;
    IF me IN (draft.started_by, draft.edited_by) THEN
        RETURN 'OWN_WORK';
    END IF;
    IF p_decision NOT IN ('PUBLISH', 'RETURN') THEN
        RETURN 'DECISION';
    END IF;
    IF p_decision = 'RETURN' THEN
        IF NULLIF(btrim(p_note), '') IS NULL THEN
            RETURN 'NOTE';
        END IF;
        UPDATE control_center.kb_versions SET status = 'DRAFT', decided_by = me, decided_at = now(),
            decision_note = btrim(p_note), updated_at = now(), version = version + 1
        WHERE id = draft.id;
    ELSE
        UPDATE control_center.kb_versions SET status = 'SUPERSEDED', updated_at = now(), version = version + 1
        WHERE article_id = p_article AND status = 'PUBLISHED';
        UPDATE control_center.kb_versions SET status = 'PUBLISHED', decided_by = me, decided_at = now(),
            decision_note = NULLIF(btrim(p_note), ''), published_at = now(), updated_at = now(), version = version + 1
        WHERE id = draft.id;
        UPDATE control_center.kb_articles SET owner_id = COALESCE(owner_id, draft.started_by),
            review_due_on = (control_center.hr_today() + make_interval(months => review_months))::date,
            review_noticed_at = NULL
        WHERE id = p_article;
    END IF;
    PERFORM control_center.kb_touch(p_article);
    PERFORM control_center.notify(ARRAY[draft.started_by, draft.edited_by], me, 'KB_DECIDED',
        article.number || CASE WHEN p_decision = 'PUBLISH' THEN ' is published: ' ELSE ' is returned: ' END || draft.title,
        COALESCE(NULLIF(btrim(p_note), ''), 'Published as written.'), '/platform/knowledge-base/' || p_article);
    RETURN 'OK';
END;
$$;

-- Who looks after it, and how often it is checked. The next review is counted from the last.
CREATE FUNCTION control_center.kb_care_set(p_article uuid, p_version bigint, p_owner uuid, p_months integer) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    article control_center.kb_articles%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_KB_PUBLISH');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_months IS NULL OR p_months NOT BETWEEN 1 AND 24 THEN
        RETURN 'MONTHS';
    END IF;
    IF p_owner IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM control_center.employees e WHERE e.id = p_owner AND e.status <> 'EXITED'
              AND e.user_id IS NOT NULL AND 'PLATFORM_SUPPORT_WORK' IN (SELECT control_center.user_permissions(e.user_id))) THEN
        RETURN 'NOT_SUPPORT';
    END IF;
    UPDATE control_center.kb_articles SET owner_id = p_owner, review_months = p_months,
        review_due_on = CASE WHEN review_due_on IS NULL THEN NULL
                             ELSE (review_due_on - make_interval(months => article.review_months)
                                   + make_interval(months => p_months))::date END,
        review_noticed_at = NULL
    WHERE id = p_article;
    PERFORM control_center.kb_touch(p_article);
    RETURN 'OK';
END;
$$;

-- The owner, or whoever may publish, says it is still right: the next review is counted from today.
CREATE FUNCTION control_center.kb_reviewed(p_article uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    article control_center.kb_articles%ROWTYPE;
BEGIN
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND OR NOT control_center.kb_reads() THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.owner_id IS DISTINCT FROM me AND NOT control_center.allowed('CC_KB_PUBLISH') THEN
        RETURN 'NOT_OWNER';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF article.retired_at IS NOT NULL OR article.review_due_on IS NULL THEN
        RETURN 'NOT_PUBLISHED';
    END IF;
    UPDATE control_center.kb_articles SET review_due_on = (control_center.hr_today()
            + make_interval(months => review_months))::date, review_noticed_at = NULL
    WHERE id = p_article;
    PERFORM control_center.kb_touch(p_article);
    RETURN 'OK';
END;
$$;

-- Takes it down: nobody is offered it again and customers no longer see it. Its versions stay.
CREATE FUNCTION control_center.kb_retire(p_article uuid, p_version bigint, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    article control_center.kb_articles%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_KB_PUBLISH');
    SELECT * INTO article FROM control_center.kb_articles WHERE id = p_article FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF article.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF article.retired_at IS NOT NULL THEN
        RETURN 'RETIRED';
    END IF;
    IF NULLIF(btrim(p_note), '') IS NULL THEN
        RETURN 'NOTE';
    END IF;
    UPDATE control_center.kb_versions SET status = 'DISCARDED', updated_at = now(), version = version + 1
    WHERE article_id = p_article AND status IN ('DRAFT', 'IN_REVIEW');
    UPDATE control_center.kb_articles SET retired_at = now(), retired_note = btrim(p_note), review_due_on = NULL
    WHERE id = p_article;
    PERFORM control_center.kb_touch(p_article);
    RETURN 'OK';
END;
$$;

-- For the daily job: tells each owner once that an article of theirs is due for review.
CREATE FUNCTION control_center.kb_review_sweep() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    due record;
    told integer := 0;
BEGIN
    FOR due IN
        UPDATE control_center.kb_articles a SET review_noticed_at = now()
        WHERE a.retired_at IS NULL AND a.review_due_on <= control_center.hr_today() AND a.review_noticed_at IS NULL
        RETURNING a.id, a.number, a.owner_id, a.review_due_on
    LOOP
        PERFORM control_center.notify(ARRAY[due.owner_id], NULL, 'KB_REVIEW_DUE',
            due.number || ' is due for review: ' || (SELECT v.title FROM control_center.kb_versions v
                                                     WHERE v.article_id = due.id AND v.status = 'PUBLISHED'),
            'Check it is still right, change it, or retire it.', '/platform/knowledge-base/' || due.id);
        told := told + 1;
    END LOOP;
    RETURN told;
END;
$$;

-- Tickets ------------------------------------------------------------------------------------------------------------------

-- Articles linked to the ticket, then published ones of its category not yet linked.
CREATE FUNCTION control_center.kb_for_ticket(p_ticket uuid) RETURNS TABLE(id uuid, number text, title text, summary text,
        audience text, category_name text, linked boolean, tickets bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    ticket_category text := (SELECT d.category FROM control_center.ticket_details d WHERE d.ticket_id = p_ticket);
BEGIN
    IF NOT control_center.kb_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.id, r.number, r.title, r.summary, r.audience, r.category_name, l.article_id IS NOT NULL, r.tickets
    FROM control_center.kb_rows() r
    LEFT JOIN control_center.kb_ticket_links l ON l.article_id = r.id AND l.ticket_id = p_ticket
    WHERE l.article_id IS NOT NULL OR (r.status = 'PUBLISHED' AND r.category = ticket_category)
    ORDER BY l.article_id IS NULL, r.tickets DESC, r.title
    LIMIT 20;
END;
$$;

CREATE FUNCTION control_center.kb_link(p_ticket uuid, p_article uuid, p_linked boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    IF NOT EXISTS (SELECT 1 FROM support_tickets WHERE id = p_ticket) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT p_linked THEN
        DELETE FROM control_center.kb_ticket_links WHERE ticket_id = p_ticket AND article_id = p_article;
        RETURN 'OK';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.kb_articles a JOIN control_center.kb_versions v
                       ON v.article_id = a.id AND v.status = 'PUBLISHED'
                   WHERE a.id = p_article AND a.retired_at IS NULL) THEN
        RETURN 'NOT_PUBLISHED';
    END IF;
    INSERT INTO control_center.kb_ticket_links (ticket_id, article_id, linked_by) VALUES (p_ticket, p_article, me)
    ON CONFLICT DO NOTHING;
    RETURN 'OK';
END;
$$;

-- Customers -------------------------------------------------------------------------------------------------------------------

-- Any signed-in member reads the published customer articles; nothing else of the knowledge base.
CREATE FUNCTION control_center.kb_help_page(p_category text, p_search text, p_limit integer, p_offset integer)
        RETURNS TABLE(id uuid, number text, title text, summary text, category text, category_name text,
        published_at timestamp with time zone, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    IF current_app_user_id() IS NULL THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT a.id, a.number, v.title, v.summary, v.category, c.name, v.published_at, count(*) OVER ()
    FROM control_center.kb_articles a
    JOIN control_center.kb_versions v ON v.article_id = a.id AND v.status = 'PUBLISHED' AND v.audience = 'CUSTOMER'
    JOIN control_center.ticket_categories c ON c.code = v.category
    WHERE a.retired_at IS NULL
      AND (p_category IS NULL OR v.category = p_category)
      AND (needle IS NULL OR position(needle IN lower(v.title)) > 0
           OR position(needle IN lower(COALESCE(v.summary, ''))) > 0 OR position(needle IN lower(v.body)) > 0)
    ORDER BY position(COALESCE(needle, '') IN lower(v.title)) = 0, v.title, a.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.kb_help_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, summary text,
        body text, category text, category_name text, published_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF current_app_user_id() IS NULL THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT a.id, a.number, v.title, v.summary, v.body, v.category, c.name, v.published_at
    FROM control_center.kb_articles a
    JOIN control_center.kb_versions v ON v.article_id = a.id AND v.status = 'PUBLISHED' AND v.audience = 'CUSTOMER'
    JOIN control_center.ticket_categories c ON c.code = v.category
    WHERE a.id = p_id AND a.retired_at IS NULL;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.kb_page(text, text, text, text, integer, integer), control_center.kb_get(uuid),
    control_center.kb_versions_of(uuid), control_center.kb_create(text, text, text, text, text),
    control_center.kb_draft_save(uuid, bigint, text, text, text, text, text), control_center.kb_submit(uuid, bigint),
    control_center.kb_discard(uuid, bigint), control_center.kb_decide(uuid, bigint, text, text),
    control_center.kb_care_set(uuid, bigint, uuid, integer), control_center.kb_reviewed(uuid, bigint),
    control_center.kb_retire(uuid, bigint, text), control_center.kb_review_sweep(),
    control_center.kb_for_ticket(uuid), control_center.kb_link(uuid, uuid, boolean),
    control_center.kb_help_page(text, text, integer, integer), control_center.kb_help_get(uuid)
TO ${approle};
