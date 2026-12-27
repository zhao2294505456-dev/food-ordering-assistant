-- 美团截图预计送达信息，仅本单成员可读；不改变订单、账单或资金状态。
CREATE TABLE IF NOT EXISTS campus_group_delivery_eta (
  group_id VARCHAR(36) PRIMARY KEY,
  eta_start DATETIME NULL,
  eta_end DATETIME NULL,
  source VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
  screenshot_at DATETIME NULL,
  version BIGINT NOT NULL DEFAULT 0,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_delivery_eta_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS campus_group_delivery_eta_draft (
  id CHAR(36) PRIMARY KEY,
  group_id VARCHAR(36) NOT NULL,
  actor_id INT NOT NULL,
  recognized_at DATETIME NOT NULL,
  expires_at DATETIME NOT NULL,
  INDEX idx_delivery_eta_draft_expiry(expires_at),
  CONSTRAINT fk_delivery_eta_draft_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
