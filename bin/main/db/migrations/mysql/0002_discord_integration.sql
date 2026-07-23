ALTER TABLE ezpay_bank_logs
    ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'MINECRAFT',
    ADD COLUMN payer_discord_id VARCHAR(32) NULL,
    ADD COLUMN payer_name VARCHAR(16) NULL,
    ADD COLUMN external_request_id VARCHAR(64) NULL,
    ADD COLUMN discord_message_id VARCHAR(32) NULL,
    ADD COLUMN received_amount BIGINT NULL,
    ADD UNIQUE INDEX uq_bank_external_request (external_request_id),
    ADD INDEX idx_bank_discord (payer_discord_id);

ALTER TABLE ezpay_card_logs
    ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'MINECRAFT',
    ADD COLUMN payer_discord_id VARCHAR(32) NULL,
    ADD COLUMN payer_name VARCHAR(16) NULL,
    ADD COLUMN external_request_id VARCHAR(64) NULL,
    ADD COLUMN discord_message_id VARCHAR(32) NULL,
    ADD UNIQUE INDEX uq_card_external_request (external_request_id),
    ADD INDEX idx_card_discord (payer_discord_id);
