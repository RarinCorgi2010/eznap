CREATE UNIQUE INDEX IF NOT EXISTS uq_ezpay_bank_content ON ezpay_bank_logs(content);
CREATE UNIQUE INDEX IF NOT EXISTS uq_ezpay_card_request_id ON ezpay_card_logs(request_id);
CREATE INDEX IF NOT EXISTS idx_ezpay_card_status_updated ON ezpay_card_logs(status, updated_at);
