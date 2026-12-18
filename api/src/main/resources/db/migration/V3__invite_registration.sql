-- A new account may claim this invitation before explicitly confirming membership.
-- Existing-account acceptance still uses a single transaction when no claim exists.
ALTER TABLE invitation
    ADD COLUMN registered_account_id uuid REFERENCES account(id),
    ADD CONSTRAINT invite_claim_matches_recipient
        CHECK (registered_account_id IS NULL OR used_by IS NULL OR registered_account_id = used_by);
