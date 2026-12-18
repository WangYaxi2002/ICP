-- From the repository root, after migrations:
-- docker compose exec -T postgres psql -X -U icp_app -d icp < tests/rls.sql
\set ON_ERROR_STOP on

-- All fixtures are rolled back, even when an assertion aborts the connection.
BEGIN;
DO $$
DECLARE
    tenant_a uuid := gen_random_uuid();
    tenant_b uuid := gen_random_uuid();
    member_a uuid := gen_random_uuid();
    member_b uuid := gen_random_uuid();
    role_a uuid := gen_random_uuid();
    role_b uuid := gen_random_uuid();
    invite_hash text := encode(sha256(gen_random_uuid()::text::bytea), 'hex');
    rows_found integer;
BEGIN
    IF current_user <> 'icp_app' OR EXISTS (
        SELECT 1 FROM pg_roles WHERE rolname = current_user AND (rolsuper OR rolbypassrls)
    ) THEN
        RAISE EXCEPTION 'RLS tests must run with the application database role';
    END IF;

    INSERT INTO tenant(id, code, name) VALUES
        (tenant_a, tenant_a::text, 'Test tenant A'), (tenant_b, tenant_b::text, 'Test tenant B');
    INSERT INTO account(id, username, display_name, password_hash) VALUES
        (member_a, member_a::text, 'Member A', 'unusable'), (member_b, member_b::text, 'Member B', 'unusable');

    PERFORM set_config('app.account_id', member_a::text, true);
    PERFORM set_config('app.tenant_id', tenant_a::text, true);
    INSERT INTO membership(tenant_id, account_id) VALUES (tenant_a, member_a);
    INSERT INTO tenant_role(id, tenant_id, name) VALUES (role_a, tenant_a, 'A role');
    INSERT INTO tenant_permission(tenant_id, permission_code) VALUES (tenant_a, 'icp:member:read');
    INSERT INTO role_permission(tenant_id, role_id, permission_code) VALUES (tenant_a, role_a, 'icp:member:read');
    INSERT INTO invitation(tenant_id, token_hash, created_by, expires_at)
        VALUES (tenant_a, invite_hash, member_a, now() + interval '48 hours');

    PERFORM set_config('app.tenant_id', tenant_b::text, true);
    INSERT INTO membership(tenant_id, account_id) VALUES (tenant_b, member_a), (tenant_b, member_b);
    INSERT INTO tenant_role(id, tenant_id, name) VALUES (role_b, tenant_b, 'B role');
    IF EXISTS (SELECT 1 FROM membership WHERE tenant_id = tenant_a)
        OR EXISTS (SELECT 1 FROM tenant_role WHERE id = role_a)
        OR EXISTS (SELECT 1 FROM invitation WHERE token_hash = invite_hash) THEN
        RAISE EXCEPTION 'Tenant B can read a tenant A record';
    END IF;

    UPDATE tenant_role SET name = 'Unexpected' WHERE id = role_a;
    GET DIAGNOSTICS rows_found = ROW_COUNT;
    IF rows_found <> 0 THEN
        RAISE EXCEPTION 'Tenant B can update a role from tenant A';
    END IF;

    BEGIN
        INSERT INTO tenant_role (tenant_id, name) VALUES (tenant_a, 'Wrong tenant');
        RAISE EXCEPTION 'Cross-tenant write was accepted';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
    BEGIN
        INSERT INTO member_role (tenant_id, account_id, role_id) VALUES (tenant_b, member_b, role_a);
        RAISE EXCEPTION 'A tenant B member received a tenant A role';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO role_permission(tenant_id, role_id, permission_code)
            VALUES (tenant_b, role_b, 'icp:member:read');
        RAISE EXCEPTION 'Assigned a permission not granted to tenant B';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    PERFORM set_config('app.tenant_id', '', true);
    SELECT count(*) INTO rows_found FROM membership WHERE tenant_id IN (tenant_a, tenant_b);
    IF rows_found <> 2 OR EXISTS (SELECT 1 FROM membership WHERE account_id = member_b) THEN
        RAISE EXCEPTION 'Pre-tenant workspace picker exposed another account or lost a membership';
    END IF;
    IF EXISTS (SELECT 1 FROM tenant_role WHERE id IN (role_a, role_b))
        OR EXISTS (SELECT 1 FROM invitation WHERE token_hash = invite_hash) THEN
        RAISE EXCEPTION 'Tenant data leaked without tenant context';
    END IF;
    IF icp_invite_tenant(invite_hash) IS DISTINCT FROM tenant_a OR icp_invite_tenant('unknown') IS NOT NULL THEN
        RAISE EXCEPTION 'Invitation lookup must resolve an exact token digest only';
    END IF;

    PERFORM set_config('app.tenant_id', tenant_a::text, true);
    UPDATE invitation SET registered_account_id = member_a WHERE token_hash = invite_hash;
    BEGIN
        UPDATE invitation SET used_by = member_b, used_at = now() WHERE token_hash = invite_hash;
        RAISE EXCEPTION 'Claimed invitation was redeemed by a different account';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    UPDATE invitation SET used_by = member_a, used_at = now() WHERE token_hash = invite_hash;

    DELETE FROM tenant_permission WHERE tenant_id = tenant_a AND permission_code = 'icp:member:read';
    IF EXISTS (SELECT 1 FROM role_permission WHERE role_id = role_a) THEN
        RAISE EXCEPTION 'Role retained a revoked tenant permission';
    END IF;
END
$$;
ROLLBACK;

-- Exercise independent transactions on the same physical connection, including
-- the empty custom GUC PostgreSQL can retain when returning it to a pool.
BEGIN;
SELECT set_config('app.tenant_id', gen_random_uuid()::text, true),
       set_config('app.account_id', gen_random_uuid()::text, true);
COMMIT;
BEGIN;
DO $$
BEGIN
    IF icp_tenant_id() IS NOT NULL OR icp_account_id() IS NOT NULL THEN
        RAISE EXCEPTION 'Context leaked into a subsequent transaction';
    END IF;
    IF EXISTS (SELECT 1 FROM membership) OR EXISTS (SELECT 1 FROM tenant_role) THEN
        RAISE EXCEPTION 'An unscoped connection can read tenant data';
    END IF;
END
$$;
ROLLBACK;
\echo Tenant isolation and connection reuse verified.
