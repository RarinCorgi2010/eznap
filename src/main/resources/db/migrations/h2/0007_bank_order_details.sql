ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS pay_bank_code VARCHAR(32);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS pay_account_number VARCHAR(64);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS pay_account_name VARCHAR(128);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS pay_content VARCHAR(128);
ALTER TABLE ezpay_bank_logs ADD COLUMN IF NOT EXISTS pay_checkout_url VARCHAR(512);
