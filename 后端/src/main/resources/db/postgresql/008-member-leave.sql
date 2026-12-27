-- 增量迁移：保留成员和餐品原记录；有效视图统一控制人数、清单与成员权限。
BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261227,1008);
ALTER TABLE campus_group_member ADD COLUMN IF NOT EXISTS left_at timestamp;
ALTER TABLE campus_group_selection ADD COLUMN IF NOT EXISTS withdrawn_at timestamp;
CREATE OR REPLACE VIEW campus_group_active_member AS
 SELECT group_id,user_id,joined_at FROM campus_group_member WHERE left_at IS NULL;
CREATE OR REPLACE VIEW campus_group_active_selection AS
 SELECT * FROM campus_group_selection WHERE withdrawn_at IS NULL;
REVOKE ALL ON campus_group_active_member,campus_group_active_selection FROM PUBLIC;
DO $access$
DECLARE r text;
BEGIN
 FOREACH r IN ARRAY ARRAY['anon','authenticated'] LOOP
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=r) THEN
   EXECUTE format('REVOKE ALL ON campus_group_active_member,campus_group_active_selection FROM %I',r);
  END IF;
 END LOOP;
END $access$;
INSERT INTO campus_schema_history(version) VALUES(8) ON CONFLICT(version) DO NOTHING;
COMMIT;
