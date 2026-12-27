-- 独立增量迁移。预检已存在的同名表；发现结构不符立即失败，不覆盖、不回填。
SELECT COUNT(*) INTO @member5_bad_columns FROM (
SELECT 'campus_group_management' t,'group_id' c,'varchar(36)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management' t,'management_version' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management' t,'publication_revision' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management' t,'recruitment_paused' c,'tinyint(1)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management' t,'owner_hidden_at' c,'datetime' ty,'YES' nu
 UNION ALL SELECT 'campus_group_management' t,'canceled_at' c,'datetime' ty,'YES' nu
 UNION ALL SELECT 'campus_group_management' t,'cancel_reason' c,'varchar(200)' ty,'YES' nu
 UNION ALL SELECT 'campus_group_publication_confirmation' t,'group_id' c,'varchar(36)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_publication_confirmation' t,'user_id' c,'int' ty,'NO' nu
 UNION ALL SELECT 'campus_group_publication_confirmation' t,'revision' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_publication_confirmation' t,'confirmed_at' c,'datetime' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'id' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'group_id' c,'varchar(36)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'actor_id' c,'int' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'action' c,'varchar(32)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'before_version' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'after_version' c,'bigint' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'note' c,'varchar(200)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_event' t,'created_at' c,'datetime' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_idempotency' t,'actor_id' c,'int' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_idempotency' t,'request_key' c,'varchar(36)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_idempotency' t,'request_hash' c,'char(64)' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_idempotency' t,'response_json' c,'text' ty,'NO' nu
 UNION ALL SELECT 'campus_group_management_idempotency' t,'created_at' c,'datetime' ty,'NO' nu
) expected JOIN information_schema.tables t ON t.table_schema=DATABASE() AND t.table_name=expected.t
LEFT JOIN information_schema.columns c ON c.table_schema=DATABASE() AND c.table_name=expected.t AND c.column_name=expected.c
WHERE c.column_name IS NULL OR LOWER(c.column_type)<>expected.ty OR c.is_nullable<>expected.nu;
SELECT COUNT(*) INTO @member5_extra_columns FROM information_schema.columns c WHERE c.table_schema=DATABASE() AND
((c.table_name='campus_group_management' AND c.column_name NOT IN ('group_id','management_version','publication_revision','recruitment_paused','owner_hidden_at','canceled_at','cancel_reason')) OR
(c.table_name='campus_group_publication_confirmation' AND c.column_name NOT IN ('group_id','user_id','revision','confirmed_at')) OR
(c.table_name='campus_group_management_event' AND c.column_name NOT IN ('id','group_id','actor_id','action','before_version','after_version','note','created_at')) OR
(c.table_name='campus_group_management_idempotency' AND c.column_name NOT IN ('actor_id','request_key','request_hash','response_json','created_at')));
SELECT COUNT(*) INTO @member5_bad_keys FROM (
SELECT 'campus_group_management' t, 'group_id' columns_expected UNION ALL
SELECT 'campus_group_publication_confirmation','group_id,user_id' UNION ALL
SELECT 'campus_group_management_event','id' UNION ALL
SELECT 'campus_group_management_idempotency','actor_id,request_key'
) e JOIN information_schema.tables t ON t.table_schema=DATABASE() AND t.table_name=e.t
LEFT JOIN (SELECT table_name,GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') cols FROM information_schema.statistics WHERE table_schema=DATABASE() AND index_name='PRIMARY' GROUP BY table_name) p ON p.table_name=e.t
WHERE p.cols IS NULL OR p.cols<>e.columns_expected;
SELECT COUNT(*) INTO @member5_bad_foreign_keys FROM (
SELECT 'campus_group_management' t UNION ALL SELECT 'campus_group_publication_confirmation' UNION ALL SELECT 'campus_group_management_event'
) e JOIN information_schema.tables t ON t.table_schema=DATABASE() AND t.table_name=e.t
LEFT JOIN information_schema.key_column_usage k ON k.table_schema=DATABASE() AND k.table_name=e.t AND k.column_name='group_id' AND k.referenced_table_name='campus_group_order' AND k.referenced_column_name='id'
WHERE k.column_name IS NULL;
SELECT COUNT(*) INTO @member5_bad_engines FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('campus_group_management','campus_group_publication_confirmation','campus_group_management_event','campus_group_management_idempotency') AND engine <> 'InnoDB';
SELECT COUNT(*) INTO @member5_bad_defaults FROM information_schema.columns WHERE table_schema=DATABASE() AND (
 (table_name='campus_group_management' AND column_name='management_version' AND NOT (column_default <=> '1')) OR
 (table_name='campus_group_management' AND column_name IN ('publication_revision','recruitment_paused') AND NOT (column_default <=> '0')) OR
 (table_name='campus_group_management_event' AND column_name='id' AND extra NOT LIKE '%auto_increment%') OR
 (table_name='campus_group_management_event' AND column_name='note' AND NOT (column_default <=> '')) OR
 (table_name IN ('campus_group_publication_confirmation','campus_group_management_event','campus_group_management_idempotency') AND column_name IN ('confirmed_at','created_at') AND UPPER(COALESCE(column_default,'')) NOT IN ('CURRENT_TIMESTAMP','CURRENT_TIMESTAMP()'))
);
SELECT COUNT(*) INTO @member5_bad_event_index FROM information_schema.tables t LEFT JOIN (
 SELECT table_name,GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') cols FROM information_schema.statistics
 WHERE table_schema=DATABASE() AND index_name='idx_management_event_group' GROUP BY table_name
) i ON i.table_name=t.table_name WHERE t.table_schema=DATABASE() AND t.table_name='campus_group_management_event' AND (i.cols IS NULL OR i.cols<>'group_id,id');
SELECT COUNT(*) INTO @member5_bad_delete_rules FROM information_schema.key_column_usage k JOIN information_schema.referential_constraints r ON r.constraint_schema=k.constraint_schema AND r.constraint_name=k.constraint_name AND r.table_name=k.table_name
WHERE k.table_schema=DATABASE() AND k.table_name IN ('campus_group_management','campus_group_publication_confirmation','campus_group_management_event') AND k.column_name='group_id' AND k.referenced_table_name='campus_group_order' AND r.delete_rule NOT IN ('RESTRICT','NO ACTION');
SELECT COUNT(*) INTO @member5_bad_retention_index FROM (
 SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') cols FROM information_schema.statistics
 WHERE table_schema=DATABASE() AND table_name='campus_group_management_idempotency' AND index_name='idx_m5_idempotency_created' GROUP BY index_name
) i WHERE i.cols<>'created_at';
SET @member5_preflight=IF(DATABASE() IS NOT NULL AND @member5_bad_columns=0 AND @member5_extra_columns=0 AND @member5_bad_keys=0 AND @member5_bad_foreign_keys=0 AND @member5_bad_engines=0 AND @member5_bad_defaults=0 AND @member5_bad_event_index=0 AND @member5_bad_delete_rules=0 AND @member5_bad_retention_index=0,'DO 0','SELECT member5_migration_preflight_incompatible_existing_tables');
PREPARE member5_check FROM @member5_preflight;
EXECUTE member5_check;
DEALLOCATE PREPARE member5_check;

-- 成员5增量迁移：显式执行；不修改或删除现有订单及关联记录。
CREATE TABLE IF NOT EXISTS campus_group_management (
  group_id VARCHAR(36) PRIMARY KEY,
  management_version BIGINT NOT NULL DEFAULT 1,
  publication_revision BIGINT NOT NULL DEFAULT 0,
  recruitment_paused BOOLEAN NOT NULL DEFAULT FALSE,
  owner_hidden_at DATETIME NULL,
  canceled_at DATETIME NULL,
  cancel_reason VARCHAR(200) NULL,
  CONSTRAINT fk_management_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS campus_group_publication_confirmation (
  group_id VARCHAR(36) NOT NULL,
  user_id INT NOT NULL,
  revision BIGINT NOT NULL,
  confirmed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (group_id, user_id),
  CONSTRAINT fk_confirmation_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS campus_group_management_event (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  group_id VARCHAR(36) NOT NULL,
  actor_id INT NOT NULL,
  action VARCHAR(32) NOT NULL,
  before_version BIGINT NOT NULL,
  after_version BIGINT NOT NULL,
  note VARCHAR(200) NOT NULL DEFAULT '',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_management_event_group (group_id,id),
  CONSTRAINT fk_management_event_group FOREIGN KEY (group_id) REFERENCES campus_group_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS campus_group_management_idempotency (
  actor_id INT NOT NULL,
  request_key VARCHAR(36) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  response_json TEXT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (actor_id, request_key),
  INDEX idx_m5_idempotency_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @member5_index_exists=(SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='campus_group_management_idempotency' AND index_name='idx_m5_idempotency_created');
SET @member5_index_sql=IF(@member5_index_exists=0,'CREATE INDEX idx_m5_idempotency_created ON campus_group_management_idempotency(created_at)','DO 0');
PREPARE member5_index_check FROM @member5_index_sql;
EXECUTE member5_index_check;
DEALLOCATE PREPARE member5_index_check;

INSERT IGNORE INTO campus_group_management (group_id)
SELECT id FROM campus_group_order;
