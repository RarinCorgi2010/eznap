CREATE INDEX IF NOT EXISTS idx_ezpay_bank_status_expired ON ezpay_bank_logs(status, expired_at);
CREATE INDEX IF NOT EXISTS idx_ezpay_bank_payer_status ON ezpay_bank_logs(payer_uuid, status);
CREATE INDEX IF NOT EXISTS idx_ezpay_bank_external ON ezpay_bank_logs(external_request_id);
CREATE INDEX IF NOT EXISTS idx_ezpay_card_status_created ON ezpay_card_logs(status, created_at);
CREATE INDEX IF NOT EXISTS idx_ezpay_card_payer_status ON ezpay_card_logs(payer_uuid, status);
CREATE INDEX IF NOT EXISTS idx_ezpay_card_external ON ezpay_card_logs(external_request_id);
CREATE TABLE IF NOT EXISTS ezpay_audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    entity_type VARCHAR(32) NOT NULL,
    entity_id BIGINT NOT NULL,
    actor VARCHAR(64) NOT NULL,
    action VARCHAR(32) NOT NULL,
    old_status VARCHAR(16),
    new_status VARCHAR(16),
    amount BIGINT,
    reason VARCHAR(255),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
