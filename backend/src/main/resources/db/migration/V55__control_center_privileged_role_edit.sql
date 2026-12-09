-- A held role cannot be made more powerful in a way that skips the second Super Admin (independent audit, QOS-002).
--
-- Giving someone a privileged role waits for another Super Admin (V43). Adding a privileged permission to a role
-- people already hold gave it to them at once: one Super Admin could give a harmless role, then edit it into an
-- access-control role. Such a change is now refused while anyone holds the role; make a new role and give it, which
-- waits for approval as any privileged role does.

DO $migration$
DECLARE
    definition text := pg_get_functiondef('control_center.role_change(uuid,bigint,text,text,boolean,text[],text,text,text)'::regprocedure);
    anchor text := '    IF EXISTS (SELECT 1 FROM control_center.roles WHERE id <> p_id AND lower(name) = lower(p_name)) THEN';
BEGIN
    IF (length(definition) - length(replace(definition, anchor, ''))) / length(anchor) <> 1 THEN
        RAISE EXCEPTION 'role_change is not as expected';
    END IF;
    EXECUTE replace(definition, anchor, $add$    -- A privileged permission new to a role that people hold would reach them without approval.
    IF EXISTS (SELECT 1 FROM control_center.permissions p
               WHERE p.code = ANY (p_permissions) AND p.privileged AND NOT p.code = ANY (was))
       AND EXISTS (SELECT 1 FROM control_center.employee_roles er WHERE er.role_id = p_id AND er.ended_at IS NULL) THEN
        RETURN 'HELD_PRIVILEGED';
    END IF;
$add$ || anchor);
END;
$migration$;
