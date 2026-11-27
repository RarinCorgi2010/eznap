ALTER TABLE ezpay_bank_logs
    ADD COLUMN pay_bank_code VARCHAR(32) NULL,
    ADD COLUMN pay_account_number VARCHAR(64) NULL,
    ADD COLUMN pay_account_name VARCHAR(128) NULL,
    ADD COLUMN pay_content VARCHAR(128) NULL,
    ADD COLUMN pay_checkout_url VARCHAR(512) NULL;
