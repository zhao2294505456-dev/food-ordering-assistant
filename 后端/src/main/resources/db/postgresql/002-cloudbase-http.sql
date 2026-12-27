BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1002);

-- 只有后端专用管理员 Key 可调用；浏览器角色没有直接执行任意 SQL 的权限。
-- 一次调用是一条语句；业务多表写入必须经 campus_atomic_* 函数。
CREATE OR REPLACE FUNCTION public.campus_sql(p_sql text,p_values jsonb DEFAULT '[]')
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER
SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $function$
DECLARE line json; columns_json jsonb; rows_json jsonb:='[]';
BEGIN
 IF p_sql IS NULL OR p_sql !~* '^\s*(SELECT|WITH|INSERT|UPDATE|DELETE)\M' OR position(';' IN p_sql)>0 THEN
  RAISE EXCEPTION '仅接受单条数据语句';
 END IF;
 IF jsonb_typeof(p_values)<>'array' THEN RAISE EXCEPTION '绑定参数必须为数组'; END IF;
 IF p_sql ~* '^\s*(INSERT|UPDATE|DELETE)\M' THEN
  p_sql := 'WITH campus_result AS ('||p_sql||') SELECT row_to_json(campus_result) FROM campus_result';
 ELSE
  p_sql := 'SELECT row_to_json(campus_result) FROM ('||p_sql||') AS campus_result';
 END IF;
 FOR line IN EXECUTE p_sql USING p_values LOOP
  IF columns_json IS NULL THEN SELECT jsonb_agg(key ORDER BY ord) INTO columns_json FROM json_each(line) WITH ORDINALITY AS fields(key,value,ord); END IF;
  rows_json:=rows_json||jsonb_build_array((SELECT jsonb_agg(value ORDER BY ord) FROM json_each(line) WITH ORDINALITY AS fields(key,value,ord)));
 END LOOP;
 RETURN jsonb_build_object('columns',coalesce(columns_json,'[]'),'rows',rows_json);
END $function$;
REVOKE ALL ON FUNCTION public.campus_sql(text,jsonb) FROM PUBLIC;
DO $permissions$
DECLARE role_name text;
BEGIN
 FOREACH role_name IN ARRAY ARRAY['anon','authenticated'] LOOP
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=role_name) THEN
   EXECUTE format('REVOKE ALL ON FUNCTION public.campus_sql(text,jsonb) FROM %I',role_name);
  END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='service_role') THEN
  GRANT EXECUTE ON FUNCTION public.campus_sql(text,jsonb) TO service_role;
 END IF;
END $permissions$;

-- 为业务 RPC 的 JSON 结果沿用当前 Java/前端字段名；不改变底层业务表结构。
CREATE OR REPLACE FUNCTION public.campus_camel(p_row jsonb) RETURNS jsonb
LANGUAGE plpgsql IMMUTABLE SET search_path=public,pg_temp AS $function$
DECLARE k text; v jsonb; part text; name text; parts text[]; result jsonb:='{}'; i integer;
BEGIN
 IF p_row IS NULL OR p_row='null' THEN RETURN 'null'; END IF;
 FOR k,v IN SELECT key,value FROM jsonb_each(p_row) LOOP
  parts:=string_to_array(k,'_'); name:=parts[1];
  FOR i IN 2..coalesce(array_length(parts,1),1) LOOP name:=name||upper(left(parts[i],1))||substr(parts[i],2); END LOOP;
  result:=result||jsonb_build_object(name,v);
 END LOOP;
 RETURN result;
END $function$;
REVOKE ALL ON FUNCTION public.campus_camel(jsonb) FROM PUBLIC;
COMMIT;
