-- 手机号验证码注册登录与老账号绑定增量表（幂等，不修改或重建已有 user 及拼单表）。
CREATE TABLE IF NOT EXISTS campus_phone_guard (
    phone CHAR(11) PRIMARY KEY,
    active_challenge VARCHAR(36) NOT NULL DEFAULT '',
    last_sent_at DATETIME NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS campus_phone_challenge (
    id VARCHAR(36) PRIMARY KEY,
    phone CHAR(11) NOT NULL,
    purpose VARCHAR(8) NOT NULL,
    actor_id INT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    code_hash VARCHAR(64) NOT NULL DEFAULT '',
    expires_at DATETIME NOT NULL,
    INDEX idx_challenge_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 各成员旧库的 user.id 可能是 INT / BIGINT，外键必须沿用实际类型与 unsigned 属性。
-- 只在尚无绑定表时创建，不修改旧用户表、已有绑定记录或用户 ID。
SET @campus_phone_user_id_type = (
    SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'id'
);
SET @campus_phone_identity_ddl = CONCAT(
    'CREATE TABLE IF NOT EXISTS campus_phone_identity (phone CHAR(11) PRIMARY KEY, user_id ',
    COALESCE(@campus_phone_user_id_type, 'INT'),
    ' NOT NULL UNIQUE, verified_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, ',
    'CONSTRAINT fk_phone_user FOREIGN KEY (user_id) REFERENCES user(id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4'
);
PREPARE campus_phone_identity_stmt FROM @campus_phone_identity_ddl;
EXECUTE campus_phone_identity_stmt;
DEALLOCATE PREPARE campus_phone_identity_stmt;

CREATE TABLE IF NOT EXISTS campus_auth_rate (
    bucket_key VARCHAR(128) PRIMARY KEY,
    hits BIGINT NOT NULL DEFAULT 1,
    expires_at DATETIME NOT NULL,
    INDEX idx_auth_rate_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
