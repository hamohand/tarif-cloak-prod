ALTER TABLE onprem_license_state
    ADD COLUMN IF NOT EXISTS activated_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS consumed_license_ids TEXT;

ALTER TABLE usage_log
    ADD COLUMN IF NOT EXISTS credits_charged INTEGER;
