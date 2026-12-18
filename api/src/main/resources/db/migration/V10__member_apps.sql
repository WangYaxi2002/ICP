ALTER TABLE membership
    ADD COLUMN app_permissions_explicit boolean NOT NULL DEFAULT false;

CREATE TABLE member_app_permission (
    tenant_id uuid NOT NULL,
    account_id uuid NOT NULL,
    permission_code text NOT NULL CHECK (permission_code IN
        ('games:room:play','weight:journal:use','ledger:book:read','ledger:book:write')),
    PRIMARY KEY (tenant_id,account_id,permission_code),
    FOREIGN KEY (tenant_id,account_id) REFERENCES membership(tenant_id,account_id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id,permission_code) REFERENCES tenant_permission(tenant_id,permission_code) ON DELETE CASCADE
);
ALTER TABLE member_app_permission ENABLE ROW LEVEL SECURITY;
ALTER TABLE member_app_permission FORCE ROW LEVEL SECURITY;
CREATE POLICY member_app_scope ON member_app_permission TO icp_app
    USING (tenant_id=icp_tenant_id()) WITH CHECK (tenant_id=icp_tenant_id());
GRANT SELECT, INSERT, DELETE ON member_app_permission TO icp_app;
