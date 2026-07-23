ALTER TABLE ezpay_bank_logs
    ADD COLUMN payer_uuid VARCHAR(36) NULL,
    ADD INDEX idx_bank_payer_uuid (payer_uuid);

ALTER TABLE ezpay_card_logs
    ADD COLUMN payer_uuid VARCHAR(36) NULL,
    ADD INDEX idx_card_payer_uuid (payer_uuid);
