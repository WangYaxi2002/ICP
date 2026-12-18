CREATE TABLE weight_entry (
    account_id uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    entry_date date NOT NULL,
    kg numeric(5,2) NOT NULL CHECK (kg BETWEEN 20 AND 400),
    note text NOT NULL DEFAULT '' CHECK (char_length(note) <= 200),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, entry_date)
);

CREATE TABLE weight_profile (
    account_id uuid PRIMARY KEY REFERENCES account(id) ON DELETE CASCADE,
    height_cm numeric(5,2) CHECK (height_cm > 0),
    goal_type text CHECK (goal_type IN ('lose', 'gain', 'maintain')),
    start_kg numeric(5,2) CHECK (start_kg BETWEEN 20 AND 400),
    target_kg numeric(5,2) CHECK (target_kg BETWEEN 20 AND 400),
    target_date date,
    CHECK (num_nonnulls(goal_type, start_kg, target_kg, target_date) IN (0, 4)),
    CHECK ((goal_type <> 'lose' OR target_kg < start_kg)
       AND (goal_type <> 'gain' OR target_kg > start_kg))
);

ALTER TABLE weight_entry ENABLE ROW LEVEL SECURITY;
ALTER TABLE weight_entry FORCE ROW LEVEL SECURITY;
CREATE POLICY personal_weight_entries ON weight_entry TO icp_app
    USING (account_id = icp_account_id()) WITH CHECK (account_id = icp_account_id());

ALTER TABLE weight_profile ENABLE ROW LEVEL SECURITY;
ALTER TABLE weight_profile FORCE ROW LEVEL SECURITY;
CREATE POLICY personal_weight_profile ON weight_profile TO icp_app
    USING (account_id = icp_account_id()) WITH CHECK (account_id = icp_account_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON weight_entry, weight_profile TO icp_app;
