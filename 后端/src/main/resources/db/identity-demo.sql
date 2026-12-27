CREATE TABLE IF NOT EXISTS identity_demo (owner INT PRIMARY KEY,ticket CHAR(36) NOT NULL UNIQUE,tail CHAR(4) NOT NULL,status VARCHAR(10) NOT NULL,reason VARCHAR(100) NOT NULL DEFAULT '') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS identity_material(ticket CHAR(36) PRIMARY KEY,front_img MEDIUMBLOB NOT NULL,back_img MEDIUMBLOB NOT NULL) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS identity_review_number(ticket CHAR(36) PRIMARY KEY,document_number CHAR(18) NOT NULL) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS identity_audit (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner INT NOT NULL,
 ticket CHAR(36) NOT NULL,
 tail CHAR(4) NOT NULL,
 action VARCHAR(24) NOT NULL,
 status VARCHAR(10) NOT NULL,
 reason VARCHAR(500) NOT NULL,
 actor_id INT NOT NULL,
 actor_role VARCHAR(10) NOT NULL,
 actor_name VARCHAR(100) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_identity_audit_owner (owner,id),
 UNIQUE KEY uk_identity_audit_action (ticket,action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- 只记录升级时仍存在的状态；迁移时间不是原审核时间，不伪造历史审核人。
INSERT INTO identity_audit(owner,ticket,tail,action,status,reason,actor_id,actor_role,actor_name)
SELECT a.owner,a.ticket,a.tail,'MIGRATED',a.status,
 CONCAT('升级前状态快照，原审核人及时间未记录。',a.reason),0,'SYSTEM','系统迁移'
FROM identity_demo a
WHERE NOT EXISTS (SELECT 1 FROM identity_audit h WHERE h.ticket=a.ticket);
