-- 仅增加可空时间戳和有效视图，不删除或重建成员、餐品、订单及审核记录。
SET @campus_leave_ddl = IF(
 EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
  AND TABLE_NAME='campus_group_member' AND COLUMN_NAME='left_at'),
 'SELECT 1','ALTER TABLE campus_group_member ADD COLUMN left_at DATETIME NULL');
PREPARE campus_leave_stmt FROM @campus_leave_ddl;
EXECUTE campus_leave_stmt;
DEALLOCATE PREPARE campus_leave_stmt;
SET @campus_leave_ddl = IF(
 EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
  AND TABLE_NAME='campus_group_selection' AND COLUMN_NAME='withdrawn_at'),
 'SELECT 1','ALTER TABLE campus_group_selection ADD COLUMN withdrawn_at DATETIME NULL');
PREPARE campus_leave_stmt FROM @campus_leave_ddl;
EXECUTE campus_leave_stmt;
DEALLOCATE PREPARE campus_leave_stmt;
CREATE OR REPLACE SQL SECURITY INVOKER VIEW campus_group_active_member AS
 SELECT group_id,user_id,joined_at FROM campus_group_member WHERE left_at IS NULL;
CREATE OR REPLACE SQL SECURITY INVOKER VIEW campus_group_active_selection AS
 SELECT * FROM campus_group_selection WHERE withdrawn_at IS NULL;
