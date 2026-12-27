BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1006);

CREATE OR REPLACE FUNCTION public.campus_dingding_snapshot(p_args jsonb) RETURNS jsonb
LANGUAGE plpgsql STABLE SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE actor integer:=(p_args->>0)::integer; gid text:=p_args->>1; facts jsonb:='[]';refs jsonb:='{}';
 row_value record;notice jsonb;kind text;ref text;member_ref text;index_value integer:=0;unread_value bigint;
BEGIN
 PERFORM campus_require_user(actor);
 IF gid IS NOT NULL AND NOT EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=gid AND user_id=actor) THEN RAISE EXCEPTION '该拼单暂时无法查看';END IF;
 FOR row_value IN SELECT g.id group_id,g.shop_name,m.user_id member_id,coalesce(nullif(u.nickname,''),'同学'||m.user_id) member_name,m.joined_at
 FROM campus_group_order g JOIN campus_group_member m ON m.group_id=g.id LEFT JOIN "user" u ON u.id=m.user_id
 WHERE m.user_id<>actor AND EXISTS(SELECT 1 FROM campus_group_member mine WHERE mine.group_id=g.id AND mine.user_id=actor)
 AND ((gid IS NOT NULL AND g.id=gid) OR(gid IS NULL AND g.owner_id=actor AND g.status IN('OPEN','READY','ORDERED')))
 ORDER BY m.joined_at DESC,g.id,m.user_id LIMIT 30 LOOP
  ref:='member:'||index_value;index_value:=index_value+1;refs:=refs||jsonb_build_object(row_value.group_id||':'||row_value.member_id,ref);
  facts:=facts||jsonb_build_array(jsonb_build_object('ref',ref,'kind','MEMBER','text',row_value.member_name||'在'||coalesce(to_char(row_value.joined_at,'MM-DD HH24:MI'),'此前')||'加入了「'||row_value.shop_name||'」拼单。',
   'occurredAt',row_value.joined_at,'unread',false,'groupId',row_value.group_id,'target','DETAIL','billVersion',NULL));
 END LOOP;
 FOR row_value IN SELECT n.*,g.shop_name FROM campus_group_notification n JOIN campus_group_order g ON g.id=n.group_id
 WHERE n.recipient_id=actor AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor) AND(gid IS NULL OR n.group_id=gid) ORDER BY n.id DESC LIMIT 40 LOOP
  notice:=campus_notice_view(to_jsonb(row_value));kind:=CASE row_value.event_type WHEN 'MEMBER_JOINED' THEN 'JOINED' WHEN 'TRANSFER_RECORDED' THEN 'TRANSFER' WHEN 'RECEIPT_CONFIRMED' THEN 'RECEIPT' ELSE 'NOTICE' END;
  ref:='notice:'||row_value.id;member_ref:=refs->>(row_value.group_id||':'||row_value.actor_id);
  IF kind='JOINED' AND member_ref IS NOT NULL THEN ref:=member_ref||':joined';END IF;
  facts:=facts||jsonb_build_array(jsonb_build_object('ref',ref,'kind',kind,'text','「'||row_value.shop_name||'」'||(notice->>'message'),
   'occurredAt',row_value.created_at,'unread',row_value.read_at IS NULL,'groupId',row_value.group_id,'target',notice->'target','billVersion',row_value.bill_version));
 END LOOP;
 SELECT count(*) INTO unread_value FROM campus_group_notification n WHERE n.recipient_id=actor AND n.read_at IS NULL
 AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor) AND(gid IS NULL OR n.group_id=gid);
 RETURN jsonb_build_object('facts',facts,'unreadCount',unread_value,'asOf',localtimestamp,'scoped',gid IS NOT NULL);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_identity(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE actor integer:=(p_args->>0)::integer;body jsonb:=p_args->1;ticket_value text:=body->>'ticket';
 application identity_demo;material identity_material;number_value text;actor_name text;status_value text:=body->>'status';reason_value text;
BEGIN
 IF p_operation='IdentityDemoController.submit' THEN
  PERFORM campus_require_user(actor);
  SELECT * INTO application FROM identity_demo WHERE owner=actor FOR UPDATE;
  IF application.owner IS NOT NULL AND application.status<>'REJECTED' THEN RAISE EXCEPTION '申请状态已变化，请刷新';END IF;
  IF application.owner IS NULL THEN INSERT INTO identity_demo(owner,ticket,tail,status,reason) VALUES(actor,ticket_value,body->>'tail','PENDING','');
  ELSE UPDATE identity_demo SET ticket=ticket_value,tail=body->>'tail',status='PENDING',reason='' WHERE owner=actor;END IF;
  INSERT INTO identity_material(ticket,front_img,back_img) VALUES(ticket_value,decode(body->>'front','base64'),decode(body->>'back','base64'));
  INSERT INTO identity_review_number(ticket,document_number) VALUES(ticket_value,body->>'number');
  SELECT username INTO actor_name FROM "user" WHERE id=actor;
  INSERT INTO identity_audit(owner,ticket,tail,action,status,reason,actor_id,actor_role,actor_name) VALUES(actor,ticket_value,body->>'tail','SUBMITTED','PENDING','提交身份材料',actor,'USER',actor_name);
  RETURN jsonb_build_object('code','200','msg','请求成功','data','已提交');
 END IF;
 SELECT username INTO actor_name FROM admin WHERE id=actor AND status<>'禁用';
 IF actor_name IS NULL THEN RAISE EXCEPTION '仅平台管理员可以审核认证，请重新登录管理端';END IF;
 SELECT * INTO application FROM identity_demo WHERE ticket=ticket_value FOR UPDATE;
 IF application.owner IS NULL OR application.status<>'PENDING' THEN RETURN jsonb_build_object('code','409','msg','该申请已处理，请刷新列表');END IF;
 IF status_value NOT IN('APPROVED','REJECTED') OR status_value IS NULL THEN RAISE EXCEPTION '审核状态无效';END IF;
 reason_value:=CASE WHEN status_value='APPROVED' THEN '' ELSE btrim(coalesce(body->>'reason','')) END;
 IF status_value='REJECTED' AND length(reason_value) NOT BETWEEN 1 AND 100 THEN RAISE EXCEPTION '请提供退回原因（最多100字）';END IF;
 IF status_value='APPROVED' THEN
  IF NOT coalesce((body->>'numberMatched')::boolean,false) OR NOT coalesce((body->>'frontBackChecked')::boolean,false) THEN RAISE EXCEPTION '请查看材料并确认号码一致、正反面清晰完整后再通过';END IF;
  SELECT * INTO material FROM identity_material WHERE ticket=ticket_value;
  SELECT document_number INTO number_value FROM identity_review_number WHERE ticket=ticket_value;
  IF material.ticket IS NULL OR number_value IS NULL THEN RAISE EXCEPTION '旧申请缺少完整材料，请退回后重新提交';END IF;
  IF encode(sha256(material.front_img),'hex') IS DISTINCT FROM body->>'frontHash' OR encode(sha256(material.back_img),'hex') IS DISTINCT FROM body->>'backHash'
   OR encode(sha256(convert_to(number_value,'UTF8')),'hex') IS DISTINCT FROM body->>'numberHash' THEN RAISE EXCEPTION '材料已变化，请重新查看后审核';END IF;
 END IF;
 UPDATE identity_demo SET status=status_value,reason=reason_value WHERE ticket=ticket_value;
 INSERT INTO identity_audit(owner,ticket,tail,action,status,reason,actor_id,actor_role,actor_name)
 VALUES(application.owner,ticket_value,application.tail,status_value,status_value,CASE WHEN status_value='APPROVED' THEN '管理员确认号码与照片一致、正反面清晰完整；仅代表材料人工审核通过' ELSE reason_value END,actor,'ADMIN',actor_name);
 -- 保留既有隐私规则：审核完成后仅留尾号和审计记录，完整号码及照片删除。
 DELETE FROM identity_material WHERE ticket=ticket_value;
 DELETE FROM identity_review_number WHERE ticket=ticket_value;
 RETURN jsonb_build_object('code','200','msg','请求成功','data','已审核');
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic(p_operation text,p_args jsonb,p_extra jsonb DEFAULT '{}') RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE result jsonb;
BEGIN
 IF jsonb_typeof(p_args)<>'array' OR jsonb_typeof(p_extra)<>'object' THEN RAISE EXCEPTION '业务参数格式无效';END IF;
 IF p_operation LIKE 'GroupOrderService.%' OR p_operation LIKE 'GroupSelectionService.%' THEN result:=campus_atomic_order(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'GroupBillService.%' THEN result:=campus_atomic_bill(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'GroupManagementService.%' THEN result:=campus_atomic_management(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'GroupCollectionService.%' OR p_operation LIKE 'GroupBillScreenshotService.%' OR p_operation LIKE 'GroupDeliveryLinkService.%'
  OR p_operation LIKE 'GroupDeliveryEtaService.%' OR p_operation='AssistantService.saveOffer' THEN result:=campus_atomic_attachment(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'MessageService.%' THEN result:=campus_atomic_message(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'GroupReportService.%' THEN result:=campus_atomic_report(p_operation,p_args,p_extra);
 ELSIF p_operation LIKE 'GroupNotificationService.%' THEN result:=campus_atomic_notice(p_operation,p_args,p_extra);
 ELSIF p_operation='DingdingFactsService.load' THEN result:=campus_dingding_snapshot(p_args);
 ELSIF p_operation LIKE 'IdentityDemoController.%' THEN result:=campus_atomic_identity(p_operation,p_args,p_extra);
 ELSE RAISE EXCEPTION '此业务事务尚未适配共享数据库，已拒绝拆分提交';END IF;
 RETURN jsonb_build_object('data',result);
EXCEPTION
 WHEN raise_exception THEN RETURN jsonb_build_object('businessError',SQLERRM);
 WHEN unique_violation THEN RETURN jsonb_build_object('businessError','记录已存在或幂等请求编号已使用，请刷新后重试');
 WHEN serialization_failure OR deadlock_detected THEN RETURN jsonb_build_object('businessError','操作发生并发冲突，请刷新后核对并重试','retryable',true);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_http_version() RETURNS integer LANGUAGE sql STABLE AS $fn$ SELECT 1 $fn$;

-- 审核所有 campus_* 函数的显式及继承权限；仅两个后端入口及版本查询开放给服务端角色。
DO $permissions$
DECLARE f record;role_name text;
BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
 WHERE n.nspname='public' AND p.proname LIKE 'campus\_%' ESCAPE '\' LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC',f.signature);
  FOREACH role_name IN ARRAY ARRAY['anon','authenticated'] LOOP
   IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=role_name) THEN EXECUTE format('REVOKE ALL ON FUNCTION %s FROM %I',f.signature,role_name);END IF;
  END LOOP;
 END LOOP;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='service_role') THEN
  GRANT EXECUTE ON FUNCTION public.campus_sql(text,jsonb),public.campus_atomic(text,jsonb,jsonb),public.campus_http_version() TO service_role;
 END IF;
END $permissions$;
INSERT INTO campus_schema_history(version) VALUES(2) ON CONFLICT(version) DO NOTHING;
COMMIT;
