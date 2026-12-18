-- Run against a migrated, disposable Compose database:
-- docker compose -p icp-verify exec -T postgres psql -X -U icp_app -d icp < tests/ledger_rls.sql
\set ON_ERROR_STOP on

BEGIN;
DO $$
DECLARE
    tenant_a uuid := gen_random_uuid();
    tenant_b uuid := gen_random_uuid();
    actor uuid := gen_random_uuid();
    a_cash uuid := gen_random_uuid();
    a_bank uuid := gen_random_uuid();
    b_cash uuid := gen_random_uuid();
    a_category uuid := gen_random_uuid();
    a_project uuid := gen_random_uuid();
    a_entry uuid := gen_random_uuid();
    balance numeric;
    affected integer;
BEGIN
    IF current_user <> 'icp_app' OR EXISTS (
        SELECT 1 FROM pg_roles WHERE rolname=current_user AND (rolsuper OR rolbypassrls)
    ) THEN
        RAISE EXCEPTION 'Use the non-privileged application role';
    END IF;

    INSERT INTO tenant(id,code,name) VALUES
        (tenant_a,tenant_a::text,'Ledger isolation A'), (tenant_b,tenant_b::text,'Ledger isolation B');
    INSERT INTO account(id,username,display_name,password_hash) VALUES
        (actor,actor::text,'Ledger isolation fixture','unusable');
    PERFORM set_config('app.account_id',actor::text,true);
    PERFORM set_config('app.tenant_id',tenant_a::text,true);
    INSERT INTO membership(tenant_id,account_id) VALUES (tenant_a,actor);
    INSERT INTO ledger_account(id,tenant_id,name,opening_balance) VALUES
        (a_cash,tenant_a,'Cash',1000), (a_bank,tenant_a,'Bank',0);
    INSERT INTO ledger_category(id,tenant_id,name,type) VALUES (a_category,tenant_a,'Sales','INCOME');
    INSERT INTO ledger_project(id,tenant_id,name,budget) VALUES (a_project,tenant_a,'Event',100);
    INSERT INTO ledger_entry(id,tenant_id,type,entry_date,amount,account_id,category_id,project_id,created_by,updated_by)
        VALUES (a_entry,tenant_a,'INCOME',current_date,50,a_cash,a_category,a_project,actor,actor);
    INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,to_account_id,created_by,updated_by)
        VALUES (tenant_a,'TRANSFER',current_date,30,a_cash,a_bank,actor,actor);
    SELECT v.balance INTO balance FROM ledger_account_balance v WHERE v.id=a_cash;
    IF balance IS DISTINCT FROM 1020::numeric THEN
        RAISE EXCEPTION 'Tenant A cash should include income and the outgoing transfer';
    END IF;
    SELECT v.balance INTO balance FROM ledger_account_balance v WHERE v.id=a_bank;
    IF balance IS DISTINCT FROM 30::numeric THEN
        RAISE EXCEPTION 'Tenant A bank should include the incoming transfer';
    END IF;

    PERFORM set_config('app.tenant_id',tenant_b::text,true);
    INSERT INTO membership(tenant_id,account_id) VALUES (tenant_b,actor);
    INSERT INTO ledger_account(id,tenant_id,name,opening_balance) VALUES (b_cash,tenant_b,'Cash',100);
    INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,created_by,updated_by)
        VALUES (tenant_b,'EXPENSE',current_date,10,b_cash,actor,actor);
    IF EXISTS (SELECT 1 FROM ledger_entry WHERE id=a_entry OR tenant_id=tenant_a)
       OR EXISTS (SELECT 1 FROM ledger_account_balance WHERE id IN (a_cash,a_bank) OR tenant_id=tenant_a)
       OR EXISTS (SELECT 1 FROM ledger_account WHERE tenant_id=tenant_a)
       OR EXISTS (SELECT 1 FROM ledger_category WHERE id=a_category)
       OR EXISTS (SELECT 1 FROM ledger_project WHERE id=a_project) THEN
        RAISE EXCEPTION 'Tenant B can see tenant A ledger data';
    END IF;
    SELECT v.balance INTO balance FROM ledger_account_balance v WHERE v.id=b_cash;
    IF balance IS DISTINCT FROM 90::numeric THEN RAISE EXCEPTION 'Tenant B balance mismatch'; END IF;
    UPDATE ledger_entry SET amount=999 WHERE id=a_entry;
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected <> 0 THEN RAISE EXCEPTION 'Updated a tenant A entry in tenant B scope'; END IF;
    BEGIN
        INSERT INTO ledger_project(tenant_id,name) VALUES (tenant_a,'Cross-tenant write');
        RAISE EXCEPTION 'RLS admitted a write with a different tenant_id';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;

    -- Each row below has tenant B as its own scope, so a rejection must come from
    -- the corresponding composite foreign key for the referenced dimension.
    BEGIN
        INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,created_by,updated_by)
            VALUES (tenant_b,'EXPENSE',current_date,1,a_cash,actor,actor);
        RAISE EXCEPTION 'Accepted another tenant’s source account';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,to_account_id,created_by,updated_by)
            VALUES (tenant_b,'TRANSFER',current_date,1,b_cash,a_bank,actor,actor);
        RAISE EXCEPTION 'Accepted another tenant’s transfer destination';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,category_id,created_by,updated_by)
            VALUES (tenant_b,'INCOME',current_date,1,b_cash,a_category,actor,actor);
        RAISE EXCEPTION 'Accepted another tenant’s category';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO ledger_entry(tenant_id,type,entry_date,amount,account_id,project_id,created_by,updated_by)
            VALUES (tenant_b,'INCOME',current_date,1,b_cash,a_project,actor,actor);
        RAISE EXCEPTION 'Accepted another tenant’s project';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;

    PERFORM set_config('app.tenant_id','',true);
    IF EXISTS (SELECT 1 FROM ledger_entry) OR EXISTS (SELECT 1 FROM ledger_account_balance) THEN
        RAISE EXCEPTION 'Missing tenant context exposed a ledger balance or entry';
    END IF;
END
$$;
ROLLBACK;
\echo PASS ledger RLS, balance view, and all cross-tenant reference constraints. Fixtures rolled back.
