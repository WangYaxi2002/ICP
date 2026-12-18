CREATE TABLE ledger_account (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    name text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 100),
    opening_balance numeric(14,2) NOT NULL DEFAULT 0,
    archived boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX ledger_account_name_idx ON ledger_account(tenant_id, lower(name));

CREATE TABLE ledger_category (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    name text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 100),
    type text NOT NULL CHECK (type IN ('INCOME', 'EXPENSE')),
    archived boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id, type)
);
CREATE UNIQUE INDEX ledger_category_name_idx ON ledger_category(tenant_id, type, lower(name));

CREATE TABLE ledger_project (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    name text NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 100),
    budget numeric(14,2) CHECK (budget >= 0),
    archived boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX ledger_project_name_idx ON ledger_project(tenant_id, lower(name));

CREATE TABLE ledger_entry (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    type text NOT NULL CHECK (type IN ('INCOME', 'EXPENSE', 'TRANSFER')),
    entry_date date NOT NULL,
    amount numeric(14,2) NOT NULL CHECK (amount > 0),
    account_id uuid NOT NULL,
    to_account_id uuid,
    category_id uuid,
    project_id uuid,
    note text NOT NULL DEFAULT '' CHECK (char_length(note) <= 500),
    created_by uuid NOT NULL REFERENCES account(id),
    updated_by uuid NOT NULL REFERENCES account(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id, account_id) REFERENCES ledger_account(tenant_id, id),
    FOREIGN KEY (tenant_id, to_account_id) REFERENCES ledger_account(tenant_id, id),
    FOREIGN KEY (tenant_id, category_id, type) REFERENCES ledger_category(tenant_id, id, type),
    FOREIGN KEY (tenant_id, project_id) REFERENCES ledger_project(tenant_id, id),
    CHECK (
        (type = 'TRANSFER' AND to_account_id IS NOT NULL AND to_account_id <> account_id AND category_id IS NULL)
        OR (type <> 'TRANSFER' AND to_account_id IS NULL)
    )
);
CREATE INDEX ledger_entry_date_idx ON ledger_entry(tenant_id, entry_date DESC, created_at DESC, id);
CREATE INDEX ledger_entry_account_idx ON ledger_entry(tenant_id, account_id, entry_date);
CREATE INDEX ledger_entry_recipient_idx ON ledger_entry(tenant_id, to_account_id, entry_date) WHERE to_account_id IS NOT NULL;
CREATE INDEX ledger_entry_project_idx ON ledger_entry(tenant_id, project_id, entry_date);
CREATE INDEX ledger_entry_category_idx ON ledger_entry(tenant_id, category_id, entry_date);

DO $$
DECLARE scoped text;
BEGIN
    FOREACH scoped IN ARRAY ARRAY['ledger_account','ledger_category','ledger_project','ledger_entry'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', scoped);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', scoped);
        EXECUTE format(
            'CREATE POLICY ledger_tenant ON %I TO icp_app
             USING (tenant_id = icp_tenant_id()) WITH CHECK (tenant_id = icp_tenant_id())', scoped);
    END LOOP;
END
$$;

-- Compute balances from the journal, so edits and deletions take effect atomically.
-- A transfer contributes one debit and one credit, without changing aggregate funds.
CREATE VIEW ledger_account_balance WITH (security_invoker = true) AS
SELECT a.id, a.tenant_id, a.name, a.opening_balance, a.archived, a.created_at,
       a.opening_balance + COALESCE(changes.total, 0) AS balance
FROM ledger_account a
LEFT JOIN (
    SELECT tenant_id, account_id, SUM(delta) AS total
    FROM (
        SELECT tenant_id, account_id, CASE WHEN type = 'INCOME' THEN amount ELSE -amount END AS delta
        FROM ledger_entry
        UNION ALL
        SELECT tenant_id, to_account_id AS account_id, amount AS delta
        FROM ledger_entry WHERE type = 'TRANSFER'
    ) entries
    GROUP BY tenant_id, account_id
) changes ON (changes.tenant_id, changes.account_id) = (a.tenant_id, a.id);

GRANT SELECT, INSERT, UPDATE (name, opening_balance, archived) ON ledger_account TO icp_app;
GRANT SELECT, INSERT, UPDATE (name, archived) ON ledger_category TO icp_app;
GRANT SELECT, INSERT, UPDATE (name, budget, archived) ON ledger_project TO icp_app;
GRANT SELECT, INSERT, DELETE, UPDATE (type, entry_date, amount, account_id, to_account_id, category_id,
                                      project_id, note, updated_by, updated_at) ON ledger_entry TO icp_app;
GRANT SELECT ON ledger_account_balance TO icp_app;
