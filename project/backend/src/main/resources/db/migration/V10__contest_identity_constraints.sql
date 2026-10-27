-- Fail on conflicting legacy identities; never discard accounts or silently rename them.
CREATE UNIQUE INDEX IF NOT EXISTS uq_contest_registration_account_type
    ON contest_accounts (contest_id, registration_id, account_type);
CREATE UNIQUE INDEX IF NOT EXISTS uq_contest_oj_prefix
    ON contests (oj_config_id, prefix);
