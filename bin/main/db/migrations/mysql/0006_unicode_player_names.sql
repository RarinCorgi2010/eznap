-- Leaf / Unicode username: VARCHAR(16) ký tự vẫn đủ protocol MC,
-- nhưng mở rộng buffer và ép utf8mb4 để tên đa byte lưu ổn định.
ALTER TABLE ezpay_card_logs MODIFY player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_bank_logs MODIFY player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_players MODIFY player_name VARCHAR(64) NOT NULL;
ALTER TABLE ezpay_bank_logs MODIFY payer_name VARCHAR(64) NULL;
ALTER TABLE ezpay_card_logs MODIFY payer_name VARCHAR(64) NULL;
