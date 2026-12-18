CREATE TABLE account (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username text NOT NULL CHECK (btrim(username) <> ''),
    display_name text NOT NULL CHECK (btrim(display_name) <> ''),
    password_hash text NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    platform_admin boolean NOT NULL DEFAULT false,
    session_version integer NOT NULL DEFAULT 0,
    must_change_password boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX account_username_idx ON account (lower(username));

CREATE TABLE tenant (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL CHECK (btrim(code) <> ''),
    name text NOT NULL CHECK (btrim(name) <> ''),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX tenant_code_idx ON tenant (lower(code));

CREATE TABLE permission (
    code text PRIMARY KEY CHECK (code ~ '^[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*$'),
    name_zh text NOT NULL CHECK (btrim(name_zh) <> ''),
    name_en text NOT NULL CHECK (btrim(name_en) <> ''),
    description text NOT NULL DEFAULT ''
);

CREATE TABLE menu (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    parent_id uuid REFERENCES menu(id),
    name_zh text NOT NULL CHECK (btrim(name_zh) <> ''),
    name_en text NOT NULL CHECK (btrim(name_en) <> ''),
    route text,
    permission_code text REFERENCES permission(code),
    sort_order integer NOT NULL DEFAULT 0,
    enabled boolean NOT NULL DEFAULT true,
    CHECK (parent_id <> id)
);
CREATE INDEX menu_parent_order_idx ON menu(parent_id, sort_order);

CREATE TABLE membership (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    account_id uuid NOT NULL REFERENCES account(id),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, account_id)
);
CREATE INDEX membership_account_idx ON membership(account_id, tenant_id);

CREATE TABLE tenant_permission (
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    permission_code text NOT NULL REFERENCES permission(code),
    PRIMARY KEY (tenant_id, permission_code)
);

CREATE TABLE tenant_role (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    name text NOT NULL CHECK (btrim(name) <> ''),
    description text NOT NULL DEFAULT '',
    is_admin boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX tenant_role_name_idx ON tenant_role(tenant_id, lower(name));
CREATE UNIQUE INDEX tenant_admin_role_idx ON tenant_role(tenant_id) WHERE is_admin;

CREATE TABLE role_permission (
    tenant_id uuid NOT NULL,
    role_id uuid NOT NULL,
    permission_code text NOT NULL,
    PRIMARY KEY (tenant_id, role_id, permission_code),
    FOREIGN KEY (tenant_id, role_id) REFERENCES tenant_role(tenant_id, id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, permission_code) REFERENCES tenant_permission(tenant_id, permission_code) ON DELETE CASCADE
);

CREATE TABLE member_role (
    tenant_id uuid NOT NULL,
    account_id uuid NOT NULL,
    role_id uuid NOT NULL,
    PRIMARY KEY (tenant_id, account_id, role_id),
    FOREIGN KEY (tenant_id, account_id) REFERENCES membership(tenant_id, account_id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, role_id) REFERENCES tenant_role(tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE invitation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenant(id),
    token_hash text NOT NULL UNIQUE CHECK (length(token_hash) = 64),
    created_by uuid NOT NULL REFERENCES account(id),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    used_at timestamptz,
    used_by uuid REFERENCES account(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id),
    CHECK ((used_at IS NULL) = (used_by IS NULL)),
    CHECK (revoked_at IS NULL OR used_at IS NULL)
);
CREATE INDEX invitation_tenant_created_idx ON invitation(tenant_id, created_at DESC);

CREATE TABLE invitation_role (
    tenant_id uuid NOT NULL,
    invitation_id uuid NOT NULL,
    role_id uuid NOT NULL,
    PRIMARY KEY (tenant_id, invitation_id, role_id),
    FOREIGN KEY (tenant_id, invitation_id) REFERENCES invitation(tenant_id, id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, role_id) REFERENCES tenant_role(tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE audit_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid REFERENCES tenant(id),
    actor_id uuid REFERENCES account(id),
    action text NOT NULL,
    subject text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_tenant_time_idx ON audit_event(tenant_id, created_at DESC, id);
