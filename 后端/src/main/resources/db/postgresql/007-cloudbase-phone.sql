BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1007);
ALTER TABLE campus_phone_challenge ADD COLUMN IF NOT EXISTS lease_token varchar(36);
ALTER TABLE campus_phone_challenge ADD COLUMN IF NOT EXISTS lease_until timestamp;

-- 预留/核验尝试先提交再调用PNVS；租约及状态检查保证并发、过期和重放不能签发第二次身份。
-- 预期业务拒绝用返回值，保留错误次数、发送额度及失败状态；意外数据库异常仍整体回滚。
CREATE OR REPLACE FUNCTION public.campus_phone_atomic(p_operation text,p_args jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE
 phone_value text:=p_args->>'phone'; actor integer:=(p_args->>'actor')::integer;
 id_value text:=p_args->>'id'; lease_value text:=p_args->>'lease'; active_id text;
 now_value timestamp:=clock_timestamp() AT TIME ZONE 'Asia/Shanghai'; sent_at timestamp;
 challenge campus_phone_challenge%ROWTYPE; member_row public."user"%ROWTYPE;
 identity_id integer; bucket text; bucket_list text[]; maximums integer[]; n integer; hits_value bigint;
 passed boolean:=coalesce((p_args->>'success')::boolean,false);
BEGIN
 IF p_operation NOT IN ('send_prepare','send_finish','verify_prepare','verify_finish') OR jsonb_typeof(p_args)<>'object'
 OR phone_value IS NULL OR phone_value !~ '^1[3-9][0-9]{9}$' OR id_value IS NULL OR id_value !~ '^[a-f0-9-]{36}$'
 OR lease_value IS NULL OR lease_value !~ '^[a-f0-9-]{36}$' THEN
  RETURN jsonb_build_object('businessError','短信请求格式无效');
 END IF;
 INSERT INTO campus_phone_guard(phone) VALUES(phone_value) ON CONFLICT(phone) DO NOTHING;
 SELECT active_challenge,last_sent_at INTO active_id,sent_at FROM campus_phone_guard WHERE phone=phone_value FOR UPDATE;
 IF actor IS NOT NULL THEN
  SELECT * INTO member_row FROM "user" WHERE id=actor FOR UPDATE;
  IF member_row.id IS NULL OR member_row.status='禁用' THEN RETURN jsonb_build_object('businessError','账号不存在或已被禁用');END IF;
 END IF;
 IF p_operation='send_prepare' THEN
  IF actor IS NOT NULL THEN
   IF EXISTS(SELECT 1 FROM campus_phone_identity WHERE user_id=actor) THEN RETURN jsonb_build_object('businessError','此账号已绑定手机号，本次暂不支持换绑');END IF;
   IF EXISTS(SELECT 1 FROM campus_phone_identity WHERE phone=phone_value) THEN RETURN jsonb_build_object('businessError','该手机号已绑定其他账号，不能自动合并账号');END IF;
  END IF;
  IF sent_at IS NOT NULL AND sent_at+interval '60 seconds'>now_value THEN RETURN jsonb_build_object('businessError','请等待60秒后再获取验证码');END IF;
  IF EXISTS(SELECT 1 FROM campus_phone_challenge WHERE id=active_id AND status='VERIFYING' AND lease_until>now_value) THEN
   RETURN jsonb_build_object('businessError','验证码正在核验，请稍后重试');END IF;
  IF coalesce(p_args->>'ipHash','') !~ '^[a-f0-9]{64}$' THEN RETURN jsonb_build_object('businessError','短信限流参数无效');END IF;
  bucket_list:=ARRAY['day:'||now_value::date,'ipday:'||(p_args->>'ipHash')||':'||now_value::date,
   'ipmin:'||(p_args->>'ipHash')||':'||to_char(now_value,'YYYY-MM-DD"T"HH24:MI'),
   'phone:'||encode(sha256(convert_to(phone_value,'UTF8')),'hex')||':'||now_value::date];
  maximums:=ARRAY[greatest(1,coalesce((p_args->>'dailyLimit')::integer,200)),30,5,10];
  FOR n IN 1..4 LOOP
   bucket:=bucket_list[n];
   INSERT INTO campus_auth_rate(bucket_key,hits,expires_at) VALUES(bucket,1,now_value+CASE WHEN n=3 THEN interval '2 minutes' ELSE interval '2 days' END)
    ON CONFLICT(bucket_key) DO UPDATE SET hits=campus_auth_rate.hits+1 RETURNING hits INTO hits_value;
   IF hits_value>maximums[n] THEN RETURN jsonb_build_object('businessError','验证码请求过于频繁，请稍后或明天重试');END IF;
  END LOOP;
  INSERT INTO campus_phone_challenge(id,phone,purpose,actor_id,status,attempts,code_hash,expires_at,lease_token,lease_until)
  VALUES(id_value,phone_value,CASE WHEN actor IS NULL THEN 'LOGIN' ELSE 'BIND' END,actor,'SENDING',0,'',now_value+interval '5 minutes',lease_value,now_value+interval '120 seconds');
  UPDATE campus_phone_guard SET active_challenge=id_value,last_sent_at=now_value WHERE phone=phone_value;
  RETURN jsonb_build_object('data','{}'::jsonb);
 END IF;
 SELECT * INTO challenge FROM campus_phone_challenge WHERE id=id_value FOR UPDATE;
 IF challenge.id IS NULL OR challenge.phone<>phone_value OR challenge.actor_id IS DISTINCT FROM actor OR active_id<>id_value
 OR challenge.purpose<>(CASE WHEN actor IS NULL THEN 'LOGIN' ELSE 'BIND' END) OR challenge.code_hash<>'' OR challenge.expires_at<=now_value THEN
  RETURN jsonb_build_object('businessError','验证码已失效或与当前操作不符，请重新获取');END IF;
 IF p_operation='send_finish' THEN
  IF challenge.status<>'SENDING' OR challenge.lease_token IS DISTINCT FROM lease_value OR challenge.lease_until IS NULL OR challenge.lease_until<=now_value THEN
   RETURN jsonb_build_object('businessError','短信发送状态已变化，请稍后重新获取');END IF;
  UPDATE campus_phone_challenge SET status=CASE WHEN passed THEN 'SENT' ELSE 'FAILED' END,lease_token=NULL,lease_until=NULL WHERE id=id_value;
  DELETE FROM campus_auth_rate WHERE expires_at<now_value;
  DELETE FROM campus_phone_challenge WHERE expires_at<now_value-interval '1 day';
  RETURN jsonb_build_object('data','{}'::jsonb);
 END IF;
 IF p_operation='verify_prepare' THEN
  IF challenge.status='VERIFYING' AND challenge.lease_until>now_value THEN RETURN jsonb_build_object('businessError','验证码正在核验，请稍后重试');END IF;
  IF challenge.status NOT IN ('SENT','VERIFYING') THEN RETURN jsonb_build_object('businessError','验证码已失效或与当前操作不符，请重新获取');END IF;
  IF challenge.attempts>=5 THEN RETURN jsonb_build_object('businessError','验证码尝试次数过多，请重新获取');END IF;
  UPDATE campus_phone_challenge SET attempts=attempts+1,status='VERIFYING',lease_token=lease_value,lease_until=now_value+interval '120 seconds' WHERE id=id_value;
  RETURN jsonb_build_object('data','{}'::jsonb);
 END IF;
 IF challenge.status<>'VERIFYING' OR challenge.lease_token IS DISTINCT FROM lease_value OR challenge.lease_until IS NULL OR challenge.lease_until<=now_value THEN
  RETURN jsonb_build_object('businessError','验证码核验状态已变化，请重新获取');END IF;
 UPDATE campus_phone_challenge SET status='FAILED',lease_token=NULL,lease_until=NULL WHERE id=id_value;
 IF NOT passed THEN
  UPDATE campus_phone_challenge SET status=CASE WHEN attempts>=5 THEN 'FAILED' ELSE 'SENT' END WHERE id=id_value;
  RETURN jsonb_build_object('businessError','验证码错误或已失效，请检查最新短信或重新获取验证码');
 END IF;
 IF actor IS NOT NULL THEN
  IF EXISTS(SELECT 1 FROM campus_phone_identity WHERE user_id=actor) THEN RETURN jsonb_build_object('businessError','此账号已绑定手机号，本次暂不支持换绑');END IF;
  IF EXISTS(SELECT 1 FROM campus_phone_identity WHERE phone=phone_value) THEN RETURN jsonb_build_object('businessError','该手机号已绑定其他账号，不能自动合并账号');END IF;
  INSERT INTO campus_phone_identity(phone,user_id) VALUES(phone_value,actor);
  UPDATE "user" SET tel=phone_value WHERE id=actor RETURNING * INTO member_row;
 ELSE
  SELECT user_id INTO identity_id FROM campus_phone_identity WHERE phone=phone_value;
  IF identity_id IS NOT NULL THEN
   SELECT * INTO member_row FROM "user" WHERE id=identity_id FOR UPDATE;
   IF member_row.id IS NULL OR member_row.status='禁用' THEN RETURN jsonb_build_object('businessError','账号不存在或已被禁用');END IF;
  ELSE
   IF coalesce(p_args->>'passwordHash','') NOT LIKE '{pbkdf2}%' OR length(coalesce(p_args->>'nickname','')) NOT BETWEEN 1 AND 20
    OR coalesce(p_args->>'username','') !~ '^p_[a-f0-9]{18}$' THEN RAISE EXCEPTION '短信账号初始化参数无效';END IF;
   INSERT INTO "user"(username,password,nickname,tel,create_time,status)
    VALUES(p_args->>'username',p_args->>'passwordHash',p_args->>'nickname',phone_value,now_value,'启用') RETURNING * INTO member_row;
   INSERT INTO campus_phone_identity(phone,user_id) VALUES(phone_value,member_row.id);
  END IF;
 END IF;
 UPDATE campus_phone_challenge SET status='VERIFIED' WHERE id=id_value;
 RETURN jsonb_build_object('data',jsonb_build_object('id',member_row.id,'username',member_row.username,'nickname',member_row.nickname,'avatarUrl',member_row.avatar_url));
END $fn$;
REVOKE ALL ON FUNCTION public.campus_phone_atomic(text,jsonb) FROM PUBLIC;
DO $permissions$
DECLARE role_name text;
BEGIN
 FOREACH role_name IN ARRAY ARRAY['anon','authenticated'] LOOP
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=role_name) THEN EXECUTE format('REVOKE ALL ON FUNCTION public.campus_phone_atomic(text,jsonb) FROM %I',role_name);END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='service_role') THEN GRANT EXECUTE ON FUNCTION public.campus_phone_atomic(text,jsonb) TO service_role;END IF;
END $permissions$;
INSERT INTO campus_schema_history(version) VALUES(3) ON CONFLICT(version) DO NOTHING;
COMMIT;
