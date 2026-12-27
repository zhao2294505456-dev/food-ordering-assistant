-- 站内拼单提醒：仅记录上线后的真实事件，不回填历史订单。
CREATE TABLE IF NOT EXISTS campus_group_notification (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    recipient_id BIGINT NOT NULL,
    group_id VARCHAR(36) NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    source_key VARCHAR(160) NOT NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(50) NOT NULL DEFAULT '',
    bill_version INT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at DATETIME NULL,
    UNIQUE KEY uk_notification_recipient_source (recipient_id, source_key),
    INDEX idx_notification_history (recipient_id, id),
    INDEX idx_notification_unread (recipient_id, read_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
