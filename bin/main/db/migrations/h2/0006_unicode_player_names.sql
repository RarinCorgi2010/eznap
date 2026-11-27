-- Leaf / Unicode username: mở rộng cột tên cho ký tự đa byte.
ALTER TABLE ezpay_card_logs ALTER COLUMN player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_bank_logs ALTER COLUMN player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_players ALTER COLUMN player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_bank_logs ALTER COLUMN payer_name VARCHAR(64);
ALTER TABLE ezpay_card_logs ALTER COLUMN payer_name VARCHAR(64);
