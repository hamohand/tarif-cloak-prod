-- Migration V48 : élargir la précision numérique des montants factures / paiements
-- (indispensable pour les forfaits DZD >= 10 000 DA ; invoice_item.unit_price était NUMERIC(10,6) < 10^4)
-- et stocker la devise réelle (DZD / EUR) sur chaque facture.

ALTER TABLE invoice_item
    ALTER COLUMN unit_price TYPE NUMERIC(16, 6);

ALTER TABLE invoice_item
    ALTER COLUMN total_price TYPE NUMERIC(14, 2);

ALTER TABLE invoice
    ALTER COLUMN total_amount TYPE NUMERIC(14, 2);

ALTER TABLE payment
    ALTER COLUMN amount TYPE NUMERIC(14, 2);

ALTER TABLE invoice
    ADD COLUMN IF NOT EXISTS currency VARCHAR(3);

UPDATE invoice i
SET currency = CASE
    WHEN LOWER(COALESCE(i.payment_provider, '')) = 'chargily' THEN 'DZD'
    WHEN EXISTS (
        SELECT 1 FROM organization o
        WHERE o.id = i.organization_id
          AND (UPPER(COALESCE(o.market_version, '')) = 'DZ' OR UPPER(COALESCE(o.country, '')) = 'DZ')
    ) THEN 'DZD'
    ELSE 'EUR'
END
WHERE i.currency IS NULL;
