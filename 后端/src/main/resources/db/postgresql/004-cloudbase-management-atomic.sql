BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1004);

CREATE OR REPLACE FUNCTION public.campus_management_view(p_id text,p_actor integer) RETURNS jsonb
LANGUAGE plpgsql STABLE SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE g campus_group_order; m campus_group_management; d timestamp; pending integer; confirmed boolean; actions jsonb:='[]'; issues boolean; can_cancel boolean; owner_only boolean;
BEGIN
 PERFORM campus_require_user(p_actor);
 SELECT * INTO g FROM campus_group_order WHERE id=p_id;
 IF g.id IS NULL OR NOT EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=p_id AND user_id=p_actor) THEN RAISE EXCEPTION '拼单不存在或无权访问'; END IF;
 SELECT * INTO m FROM campus_group_management WHERE group_id=p_id;
 SELECT deadline INTO d FROM campus_group_plan WHERE group_id=p_id;
 SELECT count(*)::integer INTO pending FROM campus_group_member a LEFT JOIN campus_group_publication_confirmation c ON c.group_id=a.group_id AND c.user_id=a.user_id
 WHERE a.group_id=p_id AND m.publication_revision<>0 AND c.revision IS DISTINCT FROM m.publication_revision;
 confirmed:=m.publication_revision=0 OR EXISTS(SELECT 1 FROM campus_group_publication_confirmation WHERE group_id=p_id AND user_id=p_actor AND revision=m.publication_revision);
 issues:=EXISTS(SELECT 1 FROM campus_group_report WHERE group_id=p_id AND status IN('PENDING','PROCESSING'));
 owner_only:=g.owner_id=p_actor;
 IF g.status='OPEN' AND NOT confirmed THEN actions:=actions||'"confirm"'::jsonb; END IF;
 IF owner_only THEN
  IF g.status='OPEN' THEN
   actions:=actions||'"publication"'::jsonb;
   IF m.recruitment_paused THEN
    IF d IS NULL OR d>localtimestamp THEN actions:=actions||'"resume"'::jsonb; END IF;
   ELSIF NOT issues THEN actions:=actions||'"pause"'::jsonb; END IF;
  END IF;
  can_cancel:=g.status IN('OPEN','READY') AND NOT issues AND g.actual_amount IS NULL AND g.ordered_platform IS NULL AND NOT EXISTS(SELECT 1 FROM campus_group_bill WHERE group_id=p_id);
  IF can_cancel THEN actions:=actions||'"cancel"'::jsonb; END IF;
  IF m.owner_hidden_at IS NOT NULL AND NOT issues AND g.status IN('CANCELLED','COMPLETED') THEN actions:=actions||'"restore"'::jsonb;
  ELSIF NOT issues AND (g.status IN('CANCELLED','COMPLETED') OR(can_cancel AND g.status='OPEN' AND (SELECT count(*) FROM campus_group_member WHERE group_id=p_id)=1)) THEN actions:=actions||'"hide"'::jsonb; END IF;
 END IF;
 RETURN jsonb_build_object('version',m.management_version,'revision',m.publication_revision,'recruitmentPaused',m.recruitment_paused,
  'hiddenForOwner',owner_only AND m.owner_hidden_at IS NOT NULL,'pendingConfirmations',pending,'confirmedByMe',confirmed,
  'expired',g.status='OPEN' AND d IS NOT NULL AND d<=localtimestamp,'cancelReason',m.cancel_reason,'canceledAt',m.canceled_at,
  'publication',jsonb_build_object('shopName',g.shop_name,'demand',g.demand,'pickupPoint',g.pickup_point,'deadline',d,'meituanUrl',g.meituan_url,'taobaoUrl',g.taobao_url),'availableActions',actions);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_management_event(p_id text,p_actor integer,p_action text,p_note text) RETURNS void
LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
DECLARE version_value bigint;
BEGIN
 UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=p_id RETURNING management_version INTO version_value;
 INSERT INTO campus_group_management_event(group_id,actor_id,action,before_version,after_version,note) VALUES(p_id,p_actor,p_action,version_value-1,version_value,p_note);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_management(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE gid text:=p_args->>0; actor integer:=(p_args->>1)::integer; key_value text:=p_args->>2; body jsonb; action_value text;
 g campus_group_order; m campus_group_management; previous campus_group_management_idempotency; hash_value text; result jsonb;
 deadline_value timestamp; old_deadline timestamp; shop text; demand_value text; pickup text; mt text; tb text; reason text; changed boolean; cancel_needed boolean;
BEGIN
 IF p_operation='GroupManagementService.view' THEN RETURN campus_management_view(gid,actor); END IF;
 IF p_operation='GroupManagementService.action' THEN action_value:=p_args->>3;body:=p_args->4;
 ELSE action_value:=CASE WHEN p_operation='GroupManagementService.publication' THEN 'publication' ELSE 'confirm' END;body:=p_args->3; END IF;
 IF key_value IS NULL OR key_value !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN RAISE EXCEPTION '请提供有效的幂等请求编号'; END IF;
 g:=campus_lock_group(gid,actor,action_value<>'confirm');
 PERFORM pg_advisory_xact_lock(hashtextextended(actor||':'||key_value,0));
 hash_value:=encode(sha256(convert_to(p_operation||':'||p_args::text,'UTF8')),'hex');
 SELECT * INTO previous FROM campus_group_management_idempotency WHERE actor_id=actor AND request_key=key_value;
 IF previous.request_hash IS NOT NULL THEN
  IF previous.request_hash<>hash_value THEN RAISE EXCEPTION '幂等请求编号已用于其他操作'; END IF;
  RETURN previous.response_json::jsonb;
 END IF;
 SELECT * INTO m FROM campus_group_management WHERE group_id=gid;
 IF body IS NULL OR body='null' THEN RAISE EXCEPTION '缺少操作内容'; END IF;
 IF action_value<>'confirm' AND m.management_version IS DISTINCT FROM (body->>'expectedVersion')::bigint THEN RAISE EXCEPTION '拼单已更新，请刷新并重新确认'; END IF;
 SELECT deadline INTO old_deadline FROM campus_group_plan WHERE group_id=gid;
 IF action_value='publication' THEN
  IF g.status<>'OPEN' THEN RAISE EXCEPTION '当前状态不允许修改发单'; END IF;
  shop:=btrim(body->>'shopName'); demand_value:=btrim(body->>'demand');pickup:=btrim(body->>'pickupPoint');mt:=body->>'meituanUrl';tb:=body->>'taobaoUrl';
  IF coalesce(length(shop),0) NOT BETWEEN 1 AND 80 OR coalesce(length(demand_value),0) NOT BETWEEN 1 AND 1000 OR coalesce(length(pickup),0) NOT BETWEEN 1 AND 120 OR mt IS NULL OR tb IS NULL THEN RAISE EXCEPTION '发布字段长度或格式无效'; END IF;
  deadline_value:=(body->>'deadline')::timestamp;
  IF deadline_value<=localtimestamp THEN RAISE EXCEPTION '截止时间需晚于当前时间'; END IF;
  changed:=g.shop_name IS DISTINCT FROM shop OR g.demand IS DISTINCT FROM demand_value OR g.pickup_point IS DISTINCT FROM pickup OR g.meituan_url IS DISTINCT FROM mt OR g.taobao_url IS DISTINCT FROM tb OR old_deadline IS DISTINCT FROM deadline_value;
  IF changed THEN
   UPDATE campus_group_order SET shop_name=shop,demand=demand_value,pickup_point=pickup,pickup_lat=CASE WHEN pickup_point<>pickup THEN NULL ELSE pickup_lat END,pickup_lng=CASE WHEN pickup_point<>pickup THEN NULL ELSE pickup_lng END,meituan_url=mt,taobao_url=tb,updated_at=localtimestamp WHERE id=gid;
   INSERT INTO campus_group_plan(group_id,deadline) VALUES(gid,deadline_value) ON CONFLICT(group_id) DO UPDATE SET deadline=excluded.deadline;
   UPDATE campus_group_management SET publication_revision=publication_revision+1 WHERE group_id=gid RETURNING * INTO m;
   INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES(gid,actor,m.publication_revision) ON CONFLICT(group_id,user_id) DO UPDATE SET revision=excluded.revision,confirmed_at=localtimestamp;
   PERFORM campus_management_event(gid,actor,'PUBLICATION_EDITED','发布信息已变更，成员需重新确认');
  END IF;
 ELSIF action_value='confirm' THEN
  IF g.status<>'OPEN' THEN RAISE EXCEPTION '当前状态不能确认发布信息'; END IF;
  IF m.publication_revision IS DISTINCT FROM (body->>'expectedRevision')::bigint THEN RAISE EXCEPTION '发布信息已更新，请重新查看'; END IF;
  IF NOT EXISTS(SELECT 1 FROM campus_group_publication_confirmation WHERE group_id=gid AND user_id=actor AND revision=m.publication_revision) THEN
   INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES(gid,actor,m.publication_revision) ON CONFLICT(group_id,user_id) DO UPDATE SET revision=excluded.revision,confirmed_at=localtimestamp;
   PERFORM campus_management_event(gid,actor,'PUBLICATION_CONFIRMED','');
  END IF;
 ELSIF action_value IN('pause','resume') THEN
  IF g.status<>'OPEN' THEN RAISE EXCEPTION '当前状态不允许修改发单'; END IF;
  IF action_value='pause' AND EXISTS(SELECT 1 FROM campus_group_report WHERE group_id=gid AND status IN('PENDING','PROCESSING')) THEN RAISE EXCEPTION '存在待处理举报，不能中止招募'; END IF;
  IF action_value='resume' AND old_deadline<=localtimestamp THEN RAISE EXCEPTION '已过截止时间，请先延长截止时间'; END IF;
  IF m.recruitment_paused<>(action_value='pause') THEN
   UPDATE campus_group_management SET recruitment_paused=(action_value='pause') WHERE group_id=gid;
   PERFORM campus_management_event(gid,actor,CASE WHEN action_value='pause' THEN 'RECRUITMENT_PAUSED' ELSE 'RECRUITMENT_RESUMED' END,'');
  END IF;
 ELSIF action_value IN('cancel','hide','restore') THEN
  IF EXISTS(SELECT 1 FROM campus_group_report WHERE group_id=gid AND status IN('PENDING','PROCESSING')) THEN RAISE EXCEPTION '存在待处理举报，不能取消或移除'; END IF;
  cancel_needed:=action_value='cancel' OR(action_value='hide' AND g.status='OPEN' AND coalesce((body->>'cancelAndHide')::boolean,false) AND (SELECT count(*) FROM campus_group_member WHERE group_id=gid)=1);
  IF cancel_needed THEN
   IF g.status NOT IN('OPEN','READY') OR g.actual_amount IS NOT NULL OR g.ordered_platform IS NOT NULL OR EXISTS(SELECT 1 FROM campus_group_bill WHERE group_id=gid) THEN RAISE EXCEPTION '存在下单或账单记录，或者当前状态不能直接取消'; END IF;
   reason:=btrim(coalesce(body->>'reason',''));
   IF length(reason) NOT BETWEEN 1 AND 200 THEN RAISE EXCEPTION '取消原因长度无效'; END IF;
   IF NOT coalesce((body->>'acknowledgedExternal')::boolean,false) THEN RAISE EXCEPTION '请确认已自行核实外部订单及款项'; END IF;
   UPDATE campus_group_order SET status='CANCELLED',updated_at=localtimestamp WHERE id=gid; g.status:='CANCELLED';
   UPDATE campus_group_management SET recruitment_paused=true,canceled_at=localtimestamp,cancel_reason=reason WHERE group_id=gid;
   PERFORM campus_management_event(gid,actor,'ORDER_CANCELLED',reason);PERFORM campus_notify(gid,actor,'ORDER_CANCELLED','cancel:'||gid);
  END IF;
  IF action_value IN('hide','restore') THEN
   IF g.status NOT IN('CANCELLED','COMPLETED') THEN RAISE EXCEPTION '请先结束拼单，再从列表移除或恢复'; END IF;
   IF action_value='hide' AND m.owner_hidden_at IS NULL THEN
    UPDATE campus_group_management SET owner_hidden_at=localtimestamp WHERE group_id=gid;PERFORM campus_management_event(gid,actor,'OWNER_HIDDEN','');
   ELSIF action_value='restore' AND m.owner_hidden_at IS NOT NULL THEN
    UPDATE campus_group_management SET owner_hidden_at=NULL WHERE group_id=gid;PERFORM campus_management_event(gid,actor,'OWNER_RESTORED','');
   END IF;
  END IF;
 ELSE RAISE EXCEPTION '不支持该操作'; END IF;
 result:=campus_management_view(gid,actor);
 INSERT INTO campus_group_management_idempotency(actor_id,request_key,request_hash,response_json) VALUES(actor,key_value,hash_value,result::text);
 RETURN result;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_attachment(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE gid text:=p_args->>0;actor integer:=(p_args->>1)::integer;body jsonb:=p_args->2;g campus_group_order;
 old_eta campus_group_delivery_eta; draft campus_group_delivery_eta_draft; version_value bigint; start_value timestamp; end_value timestamp; source_value text:='MANUAL';screenshot_value timestamp; offer campus_assistant_offer; cents integer;
BEGIN
 g:=campus_lock_group(gid,actor,true);
 IF p_operation LIKE 'GroupCollectionService.%' THEN
  IF g.status NOT IN('OPEN','READY','ORDERED') THEN RAISE EXCEPTION '拼单已结束，不能更换收款码'; END IF;
  IF p_operation='GroupCollectionService.delete' THEN DELETE FROM campus_group_collection WHERE group_id=gid;
  ELSE INSERT INTO campus_group_collection(group_id,image_png) VALUES(gid,decode(p_args->>2,'base64')) ON CONFLICT(group_id) DO UPDATE SET image_png=excluded.image_png,updated_at=localtimestamp; END IF;
  UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
 ELSIF p_operation='GroupBillScreenshotService.save' THEN
  IF g.status NOT IN('READY','ORDERED') THEN RAISE EXCEPTION '请先确认拼单成员再上传订单截图'; END IF;
  INSERT INTO campus_group_bill_screenshot(group_id,image_png) VALUES(gid,decode(p_args->>2,'base64')) ON CONFLICT(group_id) DO UPDATE SET image_png=excluded.image_png,updated_at=localtimestamp;
 ELSIF p_operation='GroupDeliveryLinkService.save' THEN
  IF g.status NOT IN('READY','ORDERED') THEN RAISE EXCEPTION '请先确认拼单清单，拼单结束后不能修改进度链接'; END IF;
  INSERT INTO campus_group_delivery_link(group_id,share_url,share_text) VALUES(gid,p_extra->>'normalizedUrl',coalesce(p_args->>2,'')) ON CONFLICT(group_id) DO UPDATE SET share_url=excluded.share_url,share_text=excluded.share_text,updated_at=localtimestamp;
 ELSIF p_operation LIKE 'GroupDeliveryEtaService.%' THEN
  IF g.status<>'ORDERED' OR g.ordered_platform IS DISTINCT FROM 'meituan' THEN RAISE EXCEPTION '仅已登记美团下单、尚未结束的拼单可更新预计送达信息'; END IF;
  SELECT * INTO old_eta FROM campus_group_delivery_eta WHERE group_id=gid;version_value:=coalesce(old_eta.version,0);
  IF version_value IS DISTINCT FROM (CASE WHEN p_operation='GroupDeliveryEtaService.clear' THEN (p_args->>2)::bigint ELSE (body->>'expectedVersion')::bigint END) THEN RAISE EXCEPTION '预计送达信息已更新，请刷新后重新核对'; END IF;
  IF p_operation='GroupDeliveryEtaService.save' THEN
   start_value:=(body->>'etaStart')::timestamp;end_value:=(body->>'etaEnd')::timestamp;
   IF start_value IS NULL OR end_value IS NULL OR end_value<start_value OR end_value-start_value>interval '6 hours' OR end_value<=localtimestamp OR end_value>localtimestamp+interval '36 hours' THEN RAISE EXCEPTION '请填写未来36小时内的有效预计送达时段，时段不超过6小时'; END IF;
   IF coalesce(body->>'recognitionId','')<>'' THEN
    SELECT * INTO draft FROM campus_group_delivery_eta_draft WHERE id=body->>'recognitionId';
    IF draft.id IS NULL OR draft.group_id<>gid OR draft.actor_id<>actor OR draft.expires_at<=localtimestamp THEN RAISE EXCEPTION '截图识别记录已失效，请重新上传或改用手动填写'; END IF;
    screenshot_value:=draft.recognized_at;source_value:='SCREENSHOT_CONFIRMED';DELETE FROM campus_group_delivery_eta_draft WHERE id=draft.id;
   END IF;
  END IF;
  INSERT INTO campus_group_delivery_eta(group_id,eta_start,eta_end,source,screenshot_at,version,updated_at) VALUES(gid,start_value,end_value,source_value,screenshot_value,version_value+1,localtimestamp)
  ON CONFLICT(group_id) DO UPDATE SET eta_start=excluded.eta_start,eta_end=excluded.eta_end,source=excluded.source,screenshot_at=excluded.screenshot_at,version=excluded.version,updated_at=excluded.updated_at;
 ELSIF p_operation='AssistantService.saveOffer' THEN
  SELECT * INTO offer FROM campus_assistant_offer WHERE group_id=gid;
  IF coalesce(offer.version,0) IS DISTINCT FROM (body->>'version')::integer THEN RAISE EXCEPTION '推荐设置已更新，请刷新后重试'; END IF;
  IF coalesce((body->>'enabled')::boolean,false) THEN
   IF g.status<>'OPEN' OR EXISTS(SELECT 1 FROM campus_group_plan WHERE group_id=gid AND deadline<=localtimestamp) THEN RAISE EXCEPTION '仅未截止且招募中的拼单可以公开参考金额'; END IF;
   IF (body->>'amount')::numeric IS NULL OR (body->>'amount')::numeric NOT BETWEEN 0.01 AND 9999.99 OR (body->>'amount')::numeric*100<>trunc((body->>'amount')::numeric*100) THEN RAISE EXCEPTION '参考金额需为0.01至9999.99元，最多两位小数'; END IF;
   cents:=((body->>'amount')::numeric*100)::integer;
  END IF;
  INSERT INTO campus_assistant_offer(group_id,available_cents,enabled,version) VALUES(gid,cents,coalesce((body->>'enabled')::boolean,false),1)
  ON CONFLICT(group_id) DO UPDATE SET available_cents=excluded.available_cents,enabled=excluded.enabled,version=campus_assistant_offer.version+1,updated_at=localtimestamp;
 ELSE RAISE EXCEPTION '不支持的私有附件操作'; END IF;
 RETURN jsonb_build_object('groupId',gid);
END $fn$;

DO $permissions$
DECLARE f record;
BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
 WHERE n.nspname='public' AND p.proname IN('campus_management_view','campus_management_event','campus_atomic_management','campus_atomic_attachment') LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC',f.signature);
 END LOOP;
END $permissions$;
COMMIT;
