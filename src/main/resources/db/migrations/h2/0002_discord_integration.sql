ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS source VARCHAR(16) DEFAULT 'MINECRAFT' NOT NULL;
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS payer_discord_id VARCHAR(32);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS payer_name VARCHAR(16);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS external_request_id VARCHAR(64);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS discord_message_id VARCHAR(32);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS received_amount BIGINT;

CREATE UNIQUE INDEX IF NOT EXISTS uq_bank_external_request ON ezpay_bank_logs (external_request_id);
CREATE INDEX IF NOT EXISTS idx_bank_discord ON ezpay_bank_logs (payer_discord_id);

ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS source VARCHAR(16) DEFAULT 'MINECRAFT' NOT NULL;
ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS payer_discord_id VARCHAR(32);
ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS payer_name VARCHAR(16);
ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS external_request_id VARCHAR(64);
ALTER TABLE ezpay_card_logs ADD COLUMN IF NOT EXISTS discord_message_id VARCHAR(32);

CREATE UNIQUE INDEX IF NOT EXISTS uq_card_external_request ON ezpay_card_logs (external_request_id);
CREATE INDEX IF NOT EXISTS idx_card_discord ON ezpay_card_logs (payer_discord_id);
