-- 增量、幂等。仅保存发起人主动填写并公开的可凑参考金额，与实际支付和分摊无关。
CREATE TABLE IF NOT EXISTS campus_assistant_offer (
    group_id VARCHAR(36) PRIMARY KEY,
    available_cents INT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    version INT NOT NULL DEFAULT 1,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_assistant_offer_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id),
    CONSTRAINT ck_assistant_offer_amount CHECK (available_cents IS NULL OR available_cents BETWEEN 1 AND 999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
