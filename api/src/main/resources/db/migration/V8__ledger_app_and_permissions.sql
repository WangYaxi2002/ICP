ALTER TABLE platform_app_catalog DROP CONSTRAINT platform_app_catalog_check;
ALTER TABLE platform_app_catalog ADD CONSTRAINT platform_app_catalog_kind CHECK (
    (parent_code IS NULL AND code ~ '^[a-z][a-z0-9_-]*$')
    OR (parent_code IS NOT DISTINCT FROM 'games'
        AND code IN ('MIND_SYNC', 'WORD_CHAIN', 'GOMOKU', 'DRAW_GUESS'))
);

INSERT INTO platform_app_catalog (code, name_zh, name_en, sort_order)
VALUES ('ledger', '灵账', 'Ling Ledger', 30);

INSERT INTO permission (code, name_zh, name_en, description) VALUES
    ('ledger:book:read', '查看灵账', 'View Ling Ledger', ''),
    ('ledger:book:write', '灵账记账与维护', 'Edit Ling Ledger', ''),
    ('weight:journal:use', '使用个人体重打卡', 'Use personal weight journal', '');

INSERT INTO menu (name_zh, name_en, route, permission_code, sort_order)
VALUES ('灵账', 'Ling Ledger', 'ledger', 'ledger:book:read', 60);

-- Existing enterprises already offered the personal journal before per-member app assignments.
CREATE POLICY weight_entitlement_backfill ON tenant_permission FOR INSERT TO icp_migrator
    WITH CHECK (permission_code = 'weight:journal:use');
INSERT INTO tenant_permission (tenant_id, permission_code)
    SELECT id, 'weight:journal:use' FROM tenant;
DROP POLICY weight_entitlement_backfill ON tenant_permission;
