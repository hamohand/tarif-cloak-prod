-- Migration V47 : idempotence des webhooks paiement (Chargily / Stripe)
-- et suivi idempotent des rappels d'expiration d'abonnement (J-7 et J-2).

CREATE TABLE IF NOT EXISTS processed_webhook_event (
    id BIGSERIAL PRIMARY KEY,
    provider VARCHAR(32) NOT NULL,
    event_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_processed_webhook_provider_event UNIQUE (provider, event_id)
);

CREATE INDEX IF NOT EXISTS idx_processed_webhook_processed_at
    ON processed_webhook_event (processed_at);

ALTER TABLE organization
    ADD COLUMN IF NOT EXISTS expiration_reminder_7d_sent_for DATE NULL;

ALTER TABLE organization
    ADD COLUMN IF NOT EXISTS expiration_reminder_2d_sent_for DATE NULL;
