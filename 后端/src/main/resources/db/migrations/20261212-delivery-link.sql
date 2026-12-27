-- 增量、幂等。仅保存发起人分享的外部外卖订单进度链接（仅本单成员可读，大厅不展示）。
CREATE TABLE IF NOT EXISTS campus_group_delivery_link (
    group_id VARCHAR(36) PRIMARY KEY,
    share_url VARCHAR(2048) NOT NULL DEFAULT '',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_delivery_link_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
