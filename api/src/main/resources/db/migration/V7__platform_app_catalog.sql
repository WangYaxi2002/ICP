CREATE TABLE platform_app_catalog (
    code text PRIMARY KEY,
    parent_code text REFERENCES platform_app_catalog(code),
    name_zh text NOT NULL CHECK (char_length(btrim(name_zh)) BETWEEN 1 AND 100),
    name_en text NOT NULL CHECK (char_length(btrim(name_en)) BETWEEN 1 AND 100),
    enabled boolean NOT NULL DEFAULT true,
    sort_order integer NOT NULL,
    CHECK (
        (parent_code IS NULL AND code IN ('games', 'weight'))
        OR (parent_code IS NOT DISTINCT FROM 'games'
            AND code IN ('MIND_SYNC', 'WORD_CHAIN', 'GOMOKU', 'DRAW_GUESS'))
    )
);

INSERT INTO platform_app_catalog (code, name_zh, name_en, sort_order) VALUES
    ('games', '休闲游戏', 'Game lounge', 10),
    ('weight', '体重打卡', 'Weight journal', 20);

INSERT INTO platform_app_catalog (code, parent_code, name_zh, name_en, sort_order) VALUES
    ('MIND_SYNC', 'games', '心意相通', 'Mind Sync', 10),
    ('WORD_CHAIN', 'games', '首尾造句', 'First & Last', 20),
    ('GOMOKU', 'games', '五子棋', 'Gomoku', 30),
    ('DRAW_GUESS', 'games', '你画我猜', 'Draw & Guess', 40);

GRANT SELECT, UPDATE (name_zh, name_en, enabled, sort_order) ON platform_app_catalog TO icp_app;
