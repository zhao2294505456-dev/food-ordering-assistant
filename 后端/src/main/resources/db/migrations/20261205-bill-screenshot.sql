-- 增量、幂等。仅保存发起人上传的实付订单截图（成员私有，经成员鉴权接口读取，不生成公开地址）。
CREATE TABLE IF NOT EXISTS campus_group_bill_screenshot (
    group_id VARCHAR(36) PRIMARY KEY,
    image_png MEDIUMBLOB NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bill_screenshot_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
