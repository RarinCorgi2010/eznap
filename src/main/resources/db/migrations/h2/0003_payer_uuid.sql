ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS payer_uuid VARCHAR(36);
ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS payer_uuid VARCHAR(36);
CREATE INDEX IF NOT EXISTS idx_bank_payer_uuid ON ezpay_bank_logs (payer_uuid);
CREATE INDEX IF NOT EXISTS idx_card_payer_uuid ON ezpay_card_logs (payer_uuid);
