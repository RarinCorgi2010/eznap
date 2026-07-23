CREATE TABLE IF NOT EXISTS ezpay_card_logs (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    uuid        VARCHAR(36)  NOT NULL,
    player_name VARCHAR(16)  NOT NULL,
    server      VARCHAR(32)  NOT NULL,
    card_type   VARCHAR(20)  NOT NULL,
    card_price  INT          NOT NULL,
    real_price  INT          DEFAULT 0,
    seri        VARCHAR(32)  NOT NULL,
    pin         VARCHAR(32)  NOT NULL,
    request_id  VARCHAR(64),
    status      VARCHAR(12)  NOT NULL,
    error_msg   TEXT,
    point_given INT          DEFAULT 0,
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NULL,
    INDEX idx_card_uuid   (uuid),
    INDEX idx_card_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ezpay_bank_logs (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    uuid         VARCHAR(36)  NOT NULL,
    player_name  VARCHAR(16)  NOT NULL,
    amount       BIGINT       NOT NULL,
    content      VARCHAR(64)  NOT NULL,
    provider     VARCHAR(16)  NOT NULL,
    bank_tx_id   VARCHAR(64)  UNIQUE,
    status       VARCHAR(12)  NOT NULL,
    point_given  INT          DEFAULT 0,
    expired_at   TIMESTAMP    NULL,
    created_at   TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP    NULL,
    INDEX idx_bank_uuid    (uuid),
    INDEX idx_bank_content (content),
    INDEX idx_bank_status  (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ezpay_players (
    uuid         VARCHAR(36)  PRIMARY KEY,
    player_name  VARCHAR(16)  NOT NULL,
    total_card   BIGINT       DEFAULT 0,
    total_bank   BIGINT       DEFAULT 0,
    total_point  BIGINT       DEFAULT 0,
    last_donate  TIMESTAMP    NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ezpay_milestones (
    uuid       VARCHAR(36)  NOT NULL,
    milestone  VARCHAR(48)  NOT NULL,
    claimed_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (uuid, milestone)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ezpay_donate_history (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    uuid        VARCHAR(36)  NOT NULL,
    amount      BIGINT       NOT NULL,
    donated_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_hist_uuid (uuid),
    INDEX idx_hist_time (donated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
