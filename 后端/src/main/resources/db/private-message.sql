-- 私信模块增量建表脚本（幂等，不修改既有商城/拼单/用户数据）。
-- 会话表：user_a 恒小于 user_b，避免 (1,2)/(2,1) 双会话。
CREATE TABLE IF NOT EXISTS campus_conversation (
    id VARCHAR(36) PRIMARY KEY,
    user_a INT NOT NULL,
    user_b INT NOT NULL,
    a_last_read_id BIGINT NOT NULL DEFAULT 0,
    b_last_read_id BIGINT NOT NULL DEFAULT 0,
    last_message_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_conversation_pair (user_a, user_b),
    INDEX idx_conversation_a (user_a, last_message_at),
    INDEX idx_conversation_b (user_b, last_message_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 消息表：撤回置 status=RECALLED 且 content 清空，历史保留占位。
CREATE TABLE IF NOT EXISTS campus_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id VARCHAR(36) NOT NULL,
    sender_id INT NOT NULL,
    content VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'SENT',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_message_conv (conversation_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 黑名单表：拉黑仅约束私信；对拼单的收窄约束在拼单查询与加入校验中实现。
CREATE TABLE IF NOT EXISTS campus_user_block (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    blocker_id INT NOT NULL,
    blocked_id INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_block (blocker_id, blocked_id),
    INDEX idx_block_blocked (blocked_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
