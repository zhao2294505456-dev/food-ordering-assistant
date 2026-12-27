-- 仅补充成员私有的原始分享文案，保留平台口令；旧记录默认空，读取时回退到原链接。
SET @campus_share_ddl = IF(
  EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='campus_group_delivery_link' AND COLUMN_NAME='share_text'),
  'SELECT 1',
  'ALTER TABLE campus_group_delivery_link ADD COLUMN share_text VARCHAR(6000) NOT NULL DEFAULT '''' AFTER share_url'
);
PREPARE campus_share_stmt FROM @campus_share_ddl;
EXECUTE campus_share_stmt;
DEALLOCATE PREPARE campus_share_stmt;
