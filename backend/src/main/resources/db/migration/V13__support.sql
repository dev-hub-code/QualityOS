-- Support tickets, notes and time-limited support access.
-- ${approle} is the unprivileged role the application connects as.

SET LOCAL check_function_bodies = off;

-- What support did while it had access. Kept as written: the application can add rows but never change them.
CREATE TABLE support_access_events (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    grant_id uuid NOT NULL,
    operator_id uuid NOT NULL,
    operator_name text NOT NULL,
    kind text NOT NULL,
    detail text NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_support_access_events_kind CHECK ((kind = ANY (ARRAY['STARTED'::text, 'VIEWED'::text, 'CHANGED'::text])))
);

ALTER TABLE ONLY support_access_events FORCE ROW LEVEL SECURITY;

-- An organisation can let ProductionOS support see its records, read-only, for a time it chooses. Nothing is shared
-- until an administrator grants it, it ends by itself, and it can be withdrawn at any moment.
CREATE TABLE support_access_grants (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    granted_by uuid NOT NULL,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    note text,
    revoked_at timestamp with time zone,
    revoked_by uuid,
    -- An organisation can let support make changes as well as read, if it chooses to. Changes are allowed for at most 24
    -- hours, and some decisions stay with the organisation's own people whatever it grants (see SupportAccessService).
    allow_changes boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_support_access_grants_change_window CHECK (((NOT allow_changes) OR (expires_at <= (granted_at + '24:00:00'::interval)))),
    CONSTRAINT ck_support_access_grants_note CHECK (((note IS NULL) OR (char_length(note) <= 500))),
    CONSTRAINT ck_support_access_grants_window CHECK (((expires_at > granted_at) AND (expires_at <= (granted_at + '7 days'::interval))))
);

ALTER TABLE ONLY support_access_grants FORCE ROW LEVEL SECURITY;

CREATE TABLE support_notes (
    id uuid NOT NULL,
    ticket_id uuid NOT NULL,
    author_id uuid NOT NULL,
    body text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    shared boolean DEFAULT false NOT NULL
);

ALTER TABLE ONLY support_notes FORCE ROW LEVEL SECURITY;

-- Private to operators. The application role has no rights on either table, so no tenant query can reach a note.
CREATE TABLE support_tickets (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    subject text NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    opened_by uuid NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    -- Customers raise their own support tickets and follow them. Tickets that support opens stay private to operators,
    -- and a note reaches the customer only when the operator shares it as a reply.
    raised_by_customer boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_support_ticket_status CHECK ((status = ANY (ARRAY['OPEN'::text, 'IN_PROGRESS'::text, 'WAITING_FOR_CUSTOMER'::text, 'RESOLVED'::text, 'CLOSED'::text])))
);

ALTER TABLE ONLY support_tickets FORCE ROW LEVEL SECURITY;

-- Only shared notes. An author who is not a member here is support, shown without a name.
CREATE FUNCTION customer_support_messages(p_id uuid, p_all boolean) RETURNS TABLE(id uuid, author text, from_support boolean, body text, created_at timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT n.id,
           CASE WHEN m.user_id IS NULL THEN 'ProductionOS support' ELSE u.full_name END,
           m.user_id IS NULL,
           n.body, n.created_at
    FROM support_tickets s
    JOIN support_notes n ON n.ticket_id = s.id AND n.shared
    JOIN users u ON u.id = n.author_id
    LEFT JOIN tenant_memberships m ON m.tenant_id = s.tenant_id AND m.user_id = n.author_id
    WHERE s.id = p_id AND s.tenant_id = current_tenant_id() AND s.raised_by_customer
      AND (p_all OR s.opened_by = current_app_user_id())
    ORDER BY n.created_at, n.id;
$$;

-- The functions below act for the signed-in member of the current organisation. p_all is true for someone who
-- manages the organisation, who sees every ticket it raised; anyone else sees only their own.
CREATE FUNCTION customer_support_open(p_subject text, p_message text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
DECLARE
    ticket UUID := gen_random_uuid();
BEGIN
    IF current_tenant_id() IS NULL OR current_app_user_id() IS NULL THEN
        RAISE EXCEPTION 'A support ticket needs a signed-in member' USING ERRCODE = '42501';
    END IF;
    INSERT INTO support_tickets (id, tenant_id, subject, opened_by, raised_by_customer)
    VALUES (ticket, current_tenant_id(), p_subject, current_app_user_id(), true);
    INSERT INTO support_notes (id, ticket_id, author_id, body, shared)
    VALUES (gen_random_uuid(), ticket, current_app_user_id(), p_message, true);
    RETURN ticket;
END;
$$;

-- A reply from the customer puts a ticket that was waiting on them, or resolved, back in support's queue.
CREATE FUNCTION customer_support_reply(p_id uuid, p_body text, p_all boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
DECLARE
    ticket support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO ticket FROM support_tickets
    WHERE id = p_id AND tenant_id = current_tenant_id() AND raised_by_customer
      AND (p_all OR opened_by = current_app_user_id())
    FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF ticket.status = 'CLOSED' THEN
        RETURN 'CLOSED';
    END IF;
    INSERT INTO support_notes (id, ticket_id, author_id, body, shared)
    VALUES (gen_random_uuid(), p_id, current_app_user_id(), p_body, true);
    UPDATE support_tickets
    SET status = CASE WHEN status IN ('WAITING_FOR_CUSTOMER', 'RESOLVED') THEN 'OPEN' ELSE status END,
        version = version + 1, updated_at = now()
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION customer_support_tickets(p_all boolean) RETURNS TABLE(id uuid, subject text, status text, opened_by text, created_at timestamp with time zone, updated_at timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT s.id, s.subject, s.status, u.full_name, s.created_at, s.updated_at
    FROM support_tickets s JOIN users u ON u.id = s.opened_by
    WHERE s.tenant_id = current_tenant_id() AND s.raised_by_customer
      AND (p_all OR s.opened_by = current_app_user_id())
    ORDER BY s.updated_at DESC, s.id DESC;
$$;

-- Who to tell about an operator's change to a ticket the customer raised.
CREATE FUNCTION platform_support_ticket_contact(p_id uuid) RETURNS TABLE(tenant_id uuid, opened_by uuid, subject text, status text, raised_by_customer boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY SELECT s.tenant_id, s.opened_by, s.subject, s.status, s.raised_by_customer
    FROM support_tickets s WHERE s.id = p_id;
END;
$$;

ALTER TABLE ONLY support_access_events
    ADD CONSTRAINT support_access_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY support_access_grants
    ADD CONSTRAINT support_access_grants_pkey PRIMARY KEY (id);

ALTER TABLE ONLY support_notes
    ADD CONSTRAINT support_notes_pkey PRIMARY KEY (id);

ALTER TABLE ONLY support_tickets
    ADD CONSTRAINT support_tickets_pkey PRIMARY KEY (id);

ALTER TABLE ONLY support_access_grants
    ADD CONSTRAINT uq_support_access_grants_tenant_id UNIQUE (tenant_id, id);

CREATE INDEX idx_support_access_events_tenant ON support_access_events USING btree (tenant_id, occurred_at DESC);

CREATE INDEX idx_support_access_grants_tenant ON support_access_grants USING btree (tenant_id, granted_at DESC);

CREATE INDEX ix_support_notes_ticket ON support_notes USING btree (ticket_id, created_at);

CREATE INDEX ix_support_tickets_status ON support_tickets USING btree (status, updated_at DESC);

CREATE INDEX ix_support_tickets_tenant ON support_tickets USING btree (tenant_id, updated_at DESC);

ALTER TABLE ONLY support_access_events
    ADD CONSTRAINT fk_support_access_events_grant FOREIGN KEY (tenant_id, grant_id) REFERENCES support_access_grants(tenant_id, id);

ALTER TABLE ONLY support_access_grants
    ADD CONSTRAINT fk_support_access_grants_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY support_notes
    ADD CONSTRAINT support_notes_author_id_fkey FOREIGN KEY (author_id) REFERENCES users(id);

ALTER TABLE ONLY support_notes
    ADD CONSTRAINT support_notes_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES support_tickets(id);

ALTER TABLE ONLY support_tickets
    ADD CONSTRAINT support_tickets_opened_by_fkey FOREIGN KEY (opened_by) REFERENCES users(id);

ALTER TABLE ONLY support_tickets
    ADD CONSTRAINT support_tickets_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

CREATE POLICY platform_only ON support_notes TO "${flyway:user}" USING (true) WITH CHECK (true);

CREATE POLICY platform_only ON support_tickets TO "${flyway:user}" USING (true) WITH CHECK (true);

CREATE POLICY tenant_isolation ON support_access_events USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON support_access_grants USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

ALTER TABLE support_access_events ENABLE ROW LEVEL SECURITY;

ALTER TABLE support_access_grants ENABLE ROW LEVEL SECURITY;

ALTER TABLE support_notes ENABLE ROW LEVEL SECURITY;

ALTER TABLE support_tickets ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON FUNCTION customer_support_messages(p_id uuid, p_all boolean) FROM PUBLIC;
GRANT ALL ON FUNCTION customer_support_messages(p_id uuid, p_all boolean) TO ${approle};

REVOKE ALL ON FUNCTION customer_support_open(p_subject text, p_message text) FROM PUBLIC;
GRANT ALL ON FUNCTION customer_support_open(p_subject text, p_message text) TO ${approle};

REVOKE ALL ON FUNCTION customer_support_reply(p_id uuid, p_body text, p_all boolean) FROM PUBLIC;
GRANT ALL ON FUNCTION customer_support_reply(p_id uuid, p_body text, p_all boolean) TO ${approle};

REVOKE ALL ON FUNCTION customer_support_tickets(p_all boolean) FROM PUBLIC;
GRANT ALL ON FUNCTION customer_support_tickets(p_all boolean) TO ${approle};

REVOKE ALL ON FUNCTION platform_support_ticket_contact(p_id uuid) FROM PUBLIC;
GRANT ALL ON FUNCTION platform_support_ticket_contact(p_id uuid) TO ${approle};

GRANT SELECT,INSERT ON TABLE support_access_events TO ${approle};

GRANT SELECT,INSERT,UPDATE ON TABLE support_access_grants TO ${approle};
