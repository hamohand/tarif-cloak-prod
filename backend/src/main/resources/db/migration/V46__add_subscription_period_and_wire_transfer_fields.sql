-- Support des périodes mensuelles/annuelles et du suivi des demandes d'activation par virement

ALTER TABLE organization ADD COLUMN IF NOT EXISTS billing_period VARCHAR(20);
ALTER TABLE organization ADD COLUMN IF NOT EXISTS subscription_start_date DATE;
ALTER TABLE organization ADD COLUMN IF NOT EXISTS subscription_end_date DATE;

UPDATE organization
SET billing_period = 'MONTHLY',
    subscription_start_date = monthly_plan_start_date,
    subscription_end_date = monthly_plan_end_date
WHERE billing_period IS NULL
  AND monthly_plan_start_date IS NOT NULL
  AND monthly_plan_end_date IS NOT NULL
  AND trial_expires_at IS NULL;

ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS pricing_plan_id BIGINT;
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS billing_period VARCHAR(20);
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS amount NUMERIC(10, 2);
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS currency VARCHAR(10);
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS payment_reference VARCHAR(50);
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS activated_at TIMESTAMP;
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS activated_start_date DATE;
ALTER TABLE quote_request ADD COLUMN IF NOT EXISTS activated_end_date DATE;

CREATE INDEX IF NOT EXISTS idx_quote_request_payment_reference ON quote_request(payment_reference);
