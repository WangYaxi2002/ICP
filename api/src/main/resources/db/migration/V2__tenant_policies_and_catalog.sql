-- A pooled connection can keep an empty custom setting after a transaction ends.
-- Both a missing setting and an empty setting must give an empty tenant scope.
CREATE FUNCTION icp_tenant_id() RETURNS uuid
LANGUAGE sql STABLE PARALLEL SAFE
AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;

CREATE FUNCTION icp_account_id() RETURNS uuid
LANGUAGE sql STABLE PARALLEL SAFE
AS $$ SELECT nullif(current_setting('app.account_id', true), '')::uuid $$;

DO $$
DECLARE
    scoped_table text;
BEGIN
    FOREACH scoped_table IN ARRAY ARRAY[
        'membership', 'tenant_role', 'tenant_permission', 'member_role',
        'role_permission', 'invitation', 'invitation_role'
    ] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', scoped_table);
        EXECUTE format(
            'CREATE POLICY tenant_scope ON %I TO icp_app
             USING (tenant_id = icp_tenant_id())
             WITH CHECK (tenant_id = icp_tenant_id())', scoped_table);
    END LOOP;
END
$$;

-- The workspace picker is the single pre-tenant membership read.
CREATE POLICY my_memberships ON membership FOR SELECT TO icp_app
    USING (icp_tenant_id() IS NULL AND account_id = icp_account_id());

-- Bootstrap tenant context for an opaque invitation URL. Only this exact-hash
-- lookup runs as the migration role; all subsequent invite operations use RLS.
CREATE POLICY invite_locator ON invitation FOR SELECT TO icp_migrator USING (true);
CREATE FUNCTION icp_invite_tenant(invite_hash text) RETURNS uuid
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog
AS $$ SELECT tenant_id FROM public.invitation WHERE token_hash = invite_hash $$;
REVOKE ALL ON FUNCTION icp_invite_tenant(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION icp_invite_tenant(text) TO icp_app;

ALTER TABLE audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;
CREATE POLICY audit_scope ON audit_event TO icp_app
    USING (tenant_id IS NOT DISTINCT FROM icp_tenant_id())
    WITH CHECK (tenant_id IS NOT DISTINCT FROM icp_tenant_id());

-- Keep schema management and Flyway history out of the runtime role.
GRANT SELECT, INSERT, UPDATE, DELETE ON account, tenant, permission, menu,
    membership, tenant_permission, tenant_role, role_permission, member_role,
    invitation, invitation_role TO icp_app;
GRANT SELECT, INSERT ON audit_event TO icp_app;

INSERT INTO permission (code, name_zh, name_en) VALUES
    ('icp:member:read',   '查看成员', 'View members'),
    ('icp:member:manage', '管理成员', 'Manage members'),
    ('icp:member:invite', '邀请成员', 'Invite members'),
    ('icp:role:read',     '查看角色', 'View roles'),
    ('icp:role:manage',   '管理角色', 'Manage roles'),
    ('icp:audit:read',    '查看审计日志', 'View audit log');

INSERT INTO menu (name_zh, name_en, route, permission_code, sort_order) VALUES
    ('成员管理', 'Members',      'members', 'icp:member:read',   10),
    ('角色管理', 'Roles',        'roles',   'icp:role:read',     20),
    ('成员邀请', 'Invitations',  'invites', 'icp:member:invite', 30),
    ('审计日志', 'Audit log',    'audit',   'icp:audit:read',    40);
