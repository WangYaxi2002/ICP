CREATE TABLE game_room (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    game text NOT NULL,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    host_id uuid,
    status text NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING','RUNNING','FINISHED')),
    phase text NOT NULL DEFAULT 'WAITING',
    phase_seq bigint NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    deadline_at timestamptz,
    next_check_at timestamptz NOT NULL DEFAULT now(),
    settings jsonb NOT NULL DEFAULT '{}',
    state jsonb NOT NULL DEFAULT '{}',
    players jsonb NOT NULL DEFAULT '[]',
    departed jsonb NOT NULL DEFAULT '[]',
    closed boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,host_id) REFERENCES membership(tenant_id,account_id)
);
CREATE INDEX game_room_lobby_idx ON game_room(tenant_id,created_at DESC) WHERE NOT closed;
CREATE INDEX game_room_clock_idx ON game_room(tenant_id,next_check_at,id) WHERE status='RUNNING' AND NOT closed;

CREATE TABLE game_room_member (
    tenant_id uuid NOT NULL,
    room_id uuid NOT NULL,
    account_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('PLAYER','SPECTATOR','REFEREE')),
    joined_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    last_seen_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    left_at timestamptz,
    PRIMARY KEY (tenant_id,room_id,account_id),
    FOREIGN KEY (tenant_id,room_id) REFERENCES game_room(tenant_id,id),
    FOREIGN KEY (tenant_id,account_id) REFERENCES membership(tenant_id,account_id)
);
CREATE UNIQUE INDEX game_single_referee ON game_room_member(tenant_id,room_id) WHERE role='REFEREE' AND left_at IS NULL;

CREATE TABLE game_report (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    room_id uuid NOT NULL,
    data jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id,room_id) REFERENCES game_room(tenant_id,id)
);
CREATE INDEX game_report_room_idx ON game_report(tenant_id,room_id,created_at DESC,id);

DO $$
DECLARE item text;
BEGIN
    FOREACH item IN ARRAY ARRAY['game_room','game_room_member','game_report'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',item);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',item);
        EXECUTE format('CREATE POLICY game_tenant ON %I TO icp_app USING (tenant_id=icp_tenant_id()) WITH CHECK (tenant_id=icp_tenant_id())',item);
    END LOOP;
END $$;
GRANT SELECT, INSERT, UPDATE ON game_room,game_room_member TO icp_app;
GRANT SELECT, INSERT ON game_report TO icp_app;
