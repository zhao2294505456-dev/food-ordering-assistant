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

BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1003);

CREATE OR REPLACE FUNCTION public.campus_require_user(p_actor integer) RETURNS void
LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
BEGIN
 IF p_actor IS NULL OR NOT EXISTS(SELECT 1 FROM "user" WHERE id=p_actor AND status<>'禁用') THEN
  RAISE EXCEPTION '请使用有效的用户账号登录';
 END IF;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_lock_group(p_id text,p_actor integer,p_owner boolean DEFAULT false)
RETURNS campus_group_order LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
DECLARE g campus_group_order;
BEGIN
 PERFORM campus_require_user(p_actor);
 SELECT * INTO g FROM campus_group_order WHERE id=p_id FOR UPDATE;
 IF g.id IS NULL OR NOT EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=p_id AND user_id=p_actor) THEN
  RAISE EXCEPTION '拼单不存在或无权访问';
 END IF;
 IF p_owner AND g.owner_id<>p_actor THEN RAISE EXCEPTION '仅发起人可以操作'; END IF;
 RETURN g;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_notify(p_id text,p_actor integer,p_type text,p_source text,p_version integer DEFAULT NULL,p_recipient integer DEFAULT NULL)
RETURNS void LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
BEGIN
 INSERT INTO campus_group_notification(group_id,recipient_id,actor_id,event_type,source_key,bill_version,actor_name)
 SELECT p_id,m.user_id,p_actor,p_type,p_source,p_version,left(coalesce(nullif(u.nickname,''),'同学'||p_actor),50)
 FROM campus_group_member m JOIN "user" u ON u.id=p_actor
 WHERE m.group_id=p_id AND m.user_id<>p_actor AND (p_recipient IS NULL OR m.user_id=p_recipient)
 ON CONFLICT(recipient_id,source_key) DO NOTHING;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_bill_event(p_bill text,p_actor integer,p_target integer,p_action text,p_note text)
RETURNS bigint LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
DECLARE event_id bigint; b campus_group_bill; actor_name text;
BEGIN
 SELECT * INTO STRICT b FROM campus_group_bill WHERE id=p_bill;
 SELECT display_name INTO actor_name FROM campus_group_bill_share WHERE bill_id=p_bill AND user_id=p_actor;
 IF actor_name IS NULL THEN RAISE EXCEPTION '账单成员不存在'; END IF;
 INSERT INTO campus_group_bill_event(bill_id,bill_version,actor_id,actor_name,target_id,action,note)
 VALUES(p_bill,b.version,p_actor,actor_name,p_target,p_action,p_note) RETURNING id INTO event_id;
 IF p_action IN ('AMOUNT_DISPUTED','TRANSFER_RECORDED') THEN
  PERFORM campus_notify(b.group_id,p_actor,p_action,'bill-event:'||event_id,b.version,(SELECT owner_id FROM campus_group_order WHERE id=b.group_id));
 ELSIF p_action='RECEIPT_CONFIRMED' THEN
  PERFORM campus_notify(b.group_id,p_actor,p_action,'bill-event:'||event_id,b.version,p_target);
 ELSIF p_action='GROUP_COMPLETED' THEN
  PERFORM campus_notify(b.group_id,p_actor,p_action,'bill-event:'||event_id,b.version);
 END IF;
 RETURN event_id;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_refresh_bill(p_bill text,p_owner integer) RETURNS void
LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
BEGIN
 UPDATE campus_group_bill SET status=CASE
  WHEN EXISTS(SELECT 1 FROM campus_group_bill_share WHERE bill_id=p_bill AND confirmed_at IS NULL) THEN 'PENDING_CONFIRMATION'
  WHEN EXISTS(SELECT 1 FROM campus_group_bill_share WHERE bill_id=p_bill AND user_id<>p_owner AND payable_amount>0 AND received_at IS NULL) THEN 'AWAITING_TRANSFER'
  ELSE 'SETTLED' END WHERE id=p_bill;
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_order(p_operation text,p_args jsonb,p_extra jsonb)
RETURNS jsonb LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE gid text; actor integer; body jsonb; g campus_group_order; gm campus_group_management; deadline_value timestamp;
 item campus_group_selection; item_id text; qty numeric; price numeric; name_value text; spec text; revision_value bigint;
BEGIN
 IF p_operation='GroupOrderService.create' THEN
  actor:=(p_args->>0)::integer; body:=p_args->1; PERFORM campus_require_user(actor);
  IF coalesce(length(btrim(body->>'shopName')),0) NOT BETWEEN 1 AND 80
   OR coalesce(length(btrim(body->>'demand')),0) NOT BETWEEN 1 AND 1000
   OR coalesce(length(btrim(body->>'pickupPoint')),0) NOT BETWEEN 1 AND 120 THEN RAISE EXCEPTION '请填写有效的店名、拼单需求和取餐地点'; END IF;
  deadline_value:=nullif(body->>'deadline','')::timestamp;
  IF deadline_value IS NOT NULL AND deadline_value<=localtimestamp THEN RAISE EXCEPTION '截止时间需晚于当前时间'; END IF;
  IF (body->>'pickupLat' IS NULL)<>(body->>'pickupLng' IS NULL) OR
   (body->>'pickupLat' IS NOT NULL AND ((body->>'pickupLat')::numeric NOT BETWEEN -90 AND 90 OR (body->>'pickupLng')::numeric NOT BETWEEN -180 AND 180)) THEN
   RAISE EXCEPTION '取餐点坐标无效'; END IF;
  gid:=gen_random_uuid()::text;
  INSERT INTO campus_group_order(id,owner_id,shop_name,demand,pickup_point,pickup_lat,pickup_lng,meituan_url,taobao_url)
  VALUES(gid,actor,btrim(body->>'shopName'),btrim(body->>'demand'),btrim(body->>'pickupPoint'),(body->>'pickupLat')::numeric,(body->>'pickupLng')::numeric,
   coalesce(body->>'meituanUrl',''),coalesce(body->>'taobaoUrl',''));
  INSERT INTO campus_group_plan(group_id,deadline) VALUES(gid,deadline_value);
  INSERT INTO campus_group_management(group_id) VALUES(gid);
  INSERT INTO campus_group_member(group_id,user_id) VALUES(gid,actor);
  INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES(gid,actor,0);
  UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
  RETURN jsonb_build_object('groupId',gid);
 END IF;
 gid:=p_args->>0; actor:=(p_args->>1)::integer; body:=p_args->2;
 IF p_operation='GroupOrderService.join' THEN
  PERFORM campus_require_user(actor);
  SELECT * INTO g FROM campus_group_order WHERE id=gid FOR UPDATE;
  IF g.id IS NULL THEN RAISE EXCEPTION '拼单不存在或无权访问'; END IF;
  IF EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=gid AND user_id=actor) THEN
   IF g.status='CANCELLED' THEN RAISE EXCEPTION '拼单已取消，不能继续加入'; END IF;
   RETURN jsonb_build_object('groupId',gid);
  END IF;
  SELECT * INTO gm FROM campus_group_management WHERE group_id=gid;
  SELECT deadline INTO deadline_value FROM campus_group_plan WHERE group_id=gid;
  IF g.status<>'OPEN' OR gm.recruitment_paused OR deadline_value<=localtimestamp THEN RAISE EXCEPTION '拼单不存在或无权访问'; END IF;
  IF EXISTS(SELECT 1 FROM campus_user_block WHERE (blocker_id=actor AND blocked_id=g.owner_id) OR(blocker_id=g.owner_id AND blocked_id=actor)) THEN RAISE EXCEPTION '你们已互相拉黑，不能加入该拼单'; END IF;
  INSERT INTO campus_group_member(group_id,user_id) VALUES(gid,actor);
  INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES(gid,actor,gm.publication_revision);
  UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
  PERFORM campus_notify(gid,actor,'MEMBER_JOINED','join:'||gid||':'||actor,NULL,g.owner_id);
  RETURN jsonb_build_object('groupId',gid);
 END IF;
 IF p_operation LIKE 'GroupSelectionService.%' THEN
  g:=campus_lock_group(gid,actor);
  SELECT deadline INTO deadline_value FROM campus_group_plan WHERE group_id=gid;
  IF g.status<>'OPEN' THEN RAISE EXCEPTION '清单已锁定，不能再修改餐品'; END IF;
  IF deadline_value<=localtimestamp THEN RAISE EXCEPTION '已过截止时间，不能再修改餐品'; END IF;
  item_id:=p_args->>2; body:=p_args->3;
  IF item_id IS NOT NULL THEN
   SELECT * INTO item FROM campus_group_selection WHERE id=item_id AND group_id=gid;
   IF item.id IS NULL OR item.user_id<>actor THEN RAISE EXCEPTION '只能修改或删除自己提交的餐品'; END IF;
   IF item.version IS DISTINCT FROM (CASE WHEN p_operation='GroupSelectionService.delete' THEN (p_args->>3)::integer ELSE (body->>'version')::integer END) THEN RAISE EXCEPTION '餐品已更新，请刷新后重新修改'; END IF;
  ELSIF (SELECT count(*) FROM campus_group_selection WHERE group_id=gid)>=300 THEN RAISE EXCEPTION '本单餐品条目已达300条，请合并同款数量'; END IF;
  IF p_operation='GroupSelectionService.delete' THEN
   DELETE FROM campus_group_selection WHERE id=item_id AND group_id=gid AND user_id=actor;
  ELSE
   name_value:=regexp_replace(btrim(coalesce(body->>'name','')),E'[\r\n]+',' ','g');
   spec:=regexp_replace(btrim(coalesce(body->>'specification','')),E'[\r\n]+',' ','g');
   qty:=(body->>'quantity')::numeric; price:=coalesce((body->>'unitPrice')::numeric,0);
   IF length(name_value) NOT BETWEEN 1 AND 80 OR length(spec)>120 THEN RAISE EXCEPTION '餐品名称或规格长度无效'; END IF;
   IF qty IS NULL OR qty NOT BETWEEN 1 AND 99 OR qty<>trunc(qty) THEN RAISE EXCEPTION '数量需为1至99的整数'; END IF;
   IF price<0 OR price>9999.99 OR price*100<>trunc(price*100) OR price*qty>9999.99 THEN RAISE EXCEPTION '参考单价或餐品小计无效'; END IF;
   IF item_id IS NULL THEN
    INSERT INTO campus_group_selection(id,group_id,user_id,name,specification,quantity,unit_price) VALUES(gen_random_uuid()::text,gid,actor,name_value,spec,qty::integer,price);
   ELSE UPDATE campus_group_selection SET name=name_value,specification=spec,quantity=qty::integer,unit_price=price,version=version+1 WHERE id=item_id AND group_id=gid; END IF;
  END IF;
 ELSE
  g:=campus_lock_group(gid,actor,true); SELECT * INTO gm FROM campus_group_management WHERE group_id=gid;
  IF p_operation='GroupOrderService.ready' THEN
   IF g.status='READY' THEN RETURN jsonb_build_object('groupId',gid); END IF;
   IF g.status<>'OPEN' THEN RAISE EXCEPTION '当前状态不能确认清单'; END IF;
   IF (SELECT count(*) FROM campus_group_member WHERE group_id=gid)<2 THEN RAISE EXCEPTION '再有一位搭子加入即可确认拼单'; END IF;
   IF gm.publication_revision<>0 AND EXISTS(SELECT 1 FROM campus_group_member m LEFT JOIN campus_group_publication_confirmation c ON c.group_id=m.group_id AND c.user_id=m.user_id WHERE m.group_id=gid AND c.revision IS DISTINCT FROM gm.publication_revision) THEN RAISE EXCEPTION '拼单信息发生重大变更，请等待所有成员重新确认'; END IF;
   UPDATE campus_group_order SET status='READY',updated_at=localtimestamp WHERE id=gid;
  ELSIF p_operation='GroupOrderService.checkout' THEN
   IF g.status NOT IN('OPEN','READY') THEN RAISE EXCEPTION '存在下单记录或当前状态不能修改下单草稿'; END IF;
   IF gm.management_version IS DISTINCT FROM (body->>'expectedVersion')::bigint THEN RAISE EXCEPTION '拼单已更新或客户端版本过旧，请刷新后重新编辑'; END IF;
   IF g.meituan_url IS DISTINCT FROM body->>'meituanUrl' OR g.taobao_url IS DISTINCT FROM body->>'taobaoUrl' THEN
    IF g.status<>'OPEN' THEN RAISE EXCEPTION '锁单后不能修改店铺链接，请先与成员确认'; END IF;
    UPDATE campus_group_management SET publication_revision=publication_revision+1 WHERE group_id=gid RETURNING publication_revision INTO revision_value;
    INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES(gid,actor,revision_value) ON CONFLICT(group_id,user_id) DO UPDATE SET revision=excluded.revision,confirmed_at=localtimestamp;
    INSERT INTO campus_group_management_event(group_id,actor_id,action,before_version,after_version,note) VALUES(gid,actor,'PUBLICATION_EDITED',gm.management_version,gm.management_version+1,'店铺链接已变更，成员需重新确认');
   END IF;
   price:=(body->>'draftActualAmount')::numeric;
   IF price IS NOT NULL AND (price<=0 OR price>9999.99 OR price*100<>trunc(price*100)) OR length(coalesce(body->>'draftOrderTail',''))>32 THEN RAISE EXCEPTION '实付金额或订单尾号无效'; END IF;
   UPDATE campus_group_order SET meituan_url=coalesce(body->>'meituanUrl',''),taobao_url=coalesce(body->>'taobaoUrl',''),draft_actual_amount=price,draft_order_tail=btrim(coalesce(body->>'draftOrderTail','')),updated_at=localtimestamp WHERE id=gid;
  ELSIF p_operation='GroupOrderService.ordered' THEN
   IF g.status<>'READY' THEN RAISE EXCEPTION '请先确认清单，再记录已下单'; END IF;
   price:=(body->>'actualAmount')::numeric;
   IF coalesce(body->>'platform','') NOT IN('meituan','taobao') OR price IS NULL OR price<=0 OR price>9999.99 OR price*100<>trunc(price*100) OR length(coalesce(body->>'orderTail',''))>32 THEN RAISE EXCEPTION '下单平台、实付金额或尾号无效'; END IF;
   UPDATE campus_group_order SET status='ORDERED',ordered_platform=body->>'platform',actual_amount=price,order_tail=btrim(coalesce(body->>'orderTail','')),updated_at=localtimestamp WHERE id=gid;
   PERFORM campus_notify(gid,actor,'ORDER_PLACED','ordered:'||gid);
  ELSE RAISE EXCEPTION '不支持的拼单操作'; END IF;
 END IF;
 UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
 RETURN jsonb_build_object('groupId',gid);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_bill(p_operation text,p_args jsonb,p_extra jsonb)
RETURNS jsonb LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE gid text:=p_args->>0; actor integer:=(p_args->>1)::integer; body jsonb:=p_args->2;
 g campus_group_order; b campus_group_bill; s campus_group_bill_share; v integer; bid text; one jsonb; eid bigint; receiving boolean; target_id integer; note_value text;
BEGIN
 g:=campus_lock_group(gid,actor);
 SELECT * INTO b FROM campus_group_bill WHERE group_id=gid ORDER BY version DESC LIMIT 1;
 IF p_operation='GroupBillService.complete' THEN
  IF g.owner_id<>actor THEN RAISE EXCEPTION '仅发起人可以最终结束拼单'; END IF;
  IF b.id IS NULL OR b.version IS DISTINCT FROM (body->>'version')::integer THEN RAISE EXCEPTION '账单版本已变化，请刷新后核对最新金额'; END IF;
  IF g.status='COMPLETED' THEN RETURN jsonb_build_object('groupId',gid); END IF;
  IF g.status<>'ORDERED' OR b.status<>'SETTLED' OR EXISTS(SELECT 1 FROM campus_group_bill_share WHERE bill_id=b.id AND (confirmed_at IS NULL OR(user_id<>actor AND payable_amount>0 AND received_at IS NULL))) THEN RAISE EXCEPTION '请先等待成员确认金额，并逐笔核对收到所有应收补款'; END IF;
  IF EXISTS(SELECT 1 FROM campus_group_report WHERE group_id=gid AND status IN('PENDING','PROCESSING')) THEN RAISE EXCEPTION '还有举报待处理，请先处理或撤回已经解决的举报'; END IF;
  UPDATE campus_group_order SET status='COMPLETED',updated_at=localtimestamp WHERE id=gid;
  PERFORM campus_bill_event(b.id,actor,NULL,'GROUP_COMPLETED','发起人确认补款已核对完毕，结束本次拼单');
 ELSE
  IF g.status NOT IN('READY','ORDERED') THEN RAISE EXCEPTION '当前状态下账单与对账记录只读'; END IF;
  IF p_operation='GroupBillService.publish' THEN
   IF actor<>g.owner_id THEN RAISE EXCEPTION '仅下单人可以发布分摊账单'; END IF;
   IF EXISTS(SELECT 1 FROM campus_group_report WHERE group_id=gid AND status IN('PENDING','PROCESSING')) THEN RAISE EXCEPTION '存在待处理举报，请先处理争议后再修改账单'; END IF;
   v:=coalesce(b.version,0);
   IF v IS DISTINCT FROM (body->>'expectedVersion')::integer THEN RAISE EXCEPTION '账单已更新，请刷新后重新编辑'; END IF;
   IF b.reconciliation_started THEN RAISE EXCEPTION '已有补款登记，不能重新发布金额；请先处理实际款项争议'; END IF;
   IF coalesce(body->>'platform','') NOT IN('meituan','taobao') OR length(coalesce(body->>'receivingInstructions',''))>300 OR length(coalesce(body->>'orderTail',''))>32 THEN RAISE EXCEPTION '下单平台或填写内容无效'; END IF;
   IF jsonb_typeof(p_extra->'shares')<>'array' OR jsonb_array_length(p_extra->'shares')<>(SELECT count(*) FROM campus_group_member WHERE group_id=gid)
    OR EXISTS(SELECT 1 FROM jsonb_array_elements(p_extra->'shares') x WHERE NOT EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=gid AND user_id=(x->>'userId')::integer))
    OR (SELECT count(DISTINCT(x->>'userId')::integer) FROM jsonb_array_elements(p_extra->'shares') x)<>jsonb_array_length(p_extra->'shares')
    OR (SELECT sum((x->>'payableAmount')::numeric) FROM jsonb_array_elements(p_extra->'shares') x) IS DISTINCT FROM (body->>'actualAmount')::numeric THEN RAISE EXCEPTION '成员或分摊金额已变化，请刷新后重新编辑'; END IF;
   IF (body->>'actualAmount')::numeric<=0 THEN RAISE EXCEPTION '实付金额无效'; END IF;
   IF b.id IS NOT NULL THEN UPDATE campus_group_bill SET status='SUPERSEDED' WHERE id=b.id; END IF;
   bid:=gen_random_uuid()::text;
   INSERT INTO campus_group_bill(id,group_id,version,status,actual_amount,discount_amount,delivery_fee,receiving_instructions)
   VALUES(bid,gid,v+1,'PENDING_CONFIRMATION',(body->>'actualAmount')::numeric,(body->>'discountAmount')::numeric,(body->>'deliveryFee')::numeric,btrim(coalesce(body->>'receivingInstructions','')));
   FOR one IN SELECT value FROM jsonb_array_elements(p_extra->'shares') LOOP
    INSERT INTO campus_group_bill_share(bill_id,user_id,display_name,items_text,food_amount,packaging_amount,discount_share,delivery_share,payable_amount)
    VALUES(bid,(one->>'userId')::integer,one->>'displayName',one->>'itemsText',(one->>'foodAmount')::numeric,(one->>'packagingAmount')::numeric,(one->>'discountShare')::numeric,(one->>'deliveryShare')::numeric,(one->>'payableAmount')::numeric);
   END LOOP;
   UPDATE campus_group_order SET status='ORDERED',ordered_platform=body->>'platform',actual_amount=(body->>'actualAmount')::numeric,order_tail=btrim(coalesce(body->>'orderTail','')),updated_at=localtimestamp WHERE id=gid;
   eid:=campus_bill_event(bid,actor,NULL,'PUBLISHED','发布分摊账单，所有成员需确认本版金额');
   PERFORM campus_notify(gid,actor,CASE WHEN g.status='READY' THEN 'ORDER_AND_BILL_PUBLISHED' ELSE 'BILL_PUBLISHED' END,'bill-event:'||eid,v+1);
  ELSE
   IF b.id IS NULL OR b.version IS DISTINCT FROM (body->>'version')::integer THEN RAISE EXCEPTION '账单版本已变化，请刷新后核对最新金额'; END IF;
   target_id:=CASE WHEN p_operation='GroupBillService.receipt' THEN (body->>'userId')::integer ELSE actor END;
   SELECT * INTO s FROM campus_group_bill_share WHERE bill_id=b.id AND user_id=target_id;
   IF s.user_id IS NULL THEN RAISE EXCEPTION '账单成员不存在'; END IF;
   note_value:=btrim(coalesce(body->>'note','')); IF length(note_value)>300 THEN RAISE EXCEPTION '填写内容超过300字'; END IF;
   CASE p_operation
    WHEN 'GroupBillService.confirm' THEN
     IF s.confirmed_at IS NOT NULL THEN RETURN jsonb_build_object('groupId',gid); END IF;
     IF b.reconciliation_started THEN RAISE EXCEPTION '账单已进入补款阶段，不能更改金额确认'; END IF;
     UPDATE campus_group_bill_share SET confirmed_at=localtimestamp,dispute_note=NULL WHERE bill_id=b.id AND user_id=actor;
     PERFORM campus_bill_event(b.id,actor,actor,'AMOUNT_CONFIRMED','确认自己承担 ¥'||s.payable_amount);
    WHEN 'GroupBillService.dispute' THEN
     IF b.reconciliation_started THEN RAISE EXCEPTION '已有补款登记，不能修改金额确认，请联系下单人核对款项'; END IF;
     IF note_value='' THEN RAISE EXCEPTION '请说明需要修改的金额或餐品'; END IF;
     IF s.dispute_note=note_value AND s.confirmed_at IS NULL THEN RETURN jsonb_build_object('groupId',gid); END IF;
     UPDATE campus_group_bill_share SET confirmed_at=NULL,dispute_note=note_value WHERE bill_id=b.id AND user_id=actor;
     PERFORM campus_bill_event(b.id,actor,actor,'AMOUNT_DISPUTED',note_value);
    WHEN 'GroupBillService.transfer' THEN
     IF actor=g.owner_id OR s.payable_amount=0 THEN RAISE EXCEPTION '你无需向下单人补款'; END IF;
     IF s.transfer_marked_at IS NOT NULL THEN RETURN jsonb_build_object('groupId',gid); END IF;
     IF b.status<>'AWAITING_TRANSFER' THEN RAISE EXCEPTION '请先等待所有成员确认金额'; END IF;
     UPDATE campus_group_bill_share SET transfer_marked_at=localtimestamp,transfer_note=note_value WHERE bill_id=b.id AND user_id=actor;
     UPDATE campus_group_bill SET reconciliation_started=true WHERE id=b.id;
     PERFORM campus_bill_event(b.id,actor,g.owner_id,'TRANSFER_RECORDED','登记向下单人补款 ¥'||s.payable_amount||'。'||note_value);
    WHEN 'GroupBillService.receipt' THEN
     IF actor<>g.owner_id THEN RAISE EXCEPTION '仅下单人可以核对收款'; END IF;
     IF actor=target_id OR s.payable_amount=0 THEN RAISE EXCEPTION '该成员无需补款'; END IF;
     receiving:=(p_args->>3)::boolean;
     IF receiving AND s.received_at IS NOT NULL THEN RETURN jsonb_build_object('groupId',gid); END IF;
     IF s.received_at IS NOT NULL THEN RAISE EXCEPTION '该笔款项已完成收款核对'; END IF;
     IF s.transfer_marked_at IS NULL THEN RAISE EXCEPTION '该成员尚未登记补款'; END IF;
     IF receiving THEN UPDATE campus_group_bill_share SET received_at=localtimestamp WHERE bill_id=b.id AND user_id=target_id;
     ELSE
      IF note_value='' THEN RAISE EXCEPTION '请填写未收到款项的说明'; END IF;
      UPDATE campus_group_bill_share SET transfer_marked_at=NULL,transfer_note=NULL WHERE bill_id=b.id AND user_id=target_id;
     END IF;
     PERFORM campus_bill_event(b.id,actor,target_id,CASE WHEN receiving THEN 'RECEIPT_CONFIRMED' ELSE 'RECEIPT_REJECTED' END,
      CASE WHEN receiving THEN '核对收到 ' ELSE '未核对到 ' END||s.display_name||' 的 ¥'||s.payable_amount||'。'||note_value);
    ELSE RAISE EXCEPTION '不支持的账单操作';
   END CASE;
   PERFORM campus_refresh_bill(b.id,g.owner_id);
  END IF;
 END IF;
 UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
 RETURN jsonb_build_object('groupId',gid);
END $fn$;

-- 辅助函数不向客户端角色授权。最终入口将在全部业务函数迁移完成后统一授权。
DO $permissions$
DECLARE f record;
BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
  WHERE n.nspname='public' AND p.proname IN('campus_require_user','campus_lock_group','campus_notify','campus_bill_event','campus_refresh_bill','campus_atomic_order','campus_atomic_bill') LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC',f.signature);
 END LOOP;
END $permissions$;
COMMIT;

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

BEGIN;
SET LOCAL search_path TO public;
SELECT pg_advisory_xact_lock(20261224,1005);

CREATE OR REPLACE FUNCTION public.campus_conversation_view(p_id text,p_actor integer) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp AS $fn$
DECLARE c campus_conversation; peer integer; u "user"; last_message campus_message; unread_value bigint;
BEGIN
 SELECT * INTO c FROM campus_conversation WHERE id=p_id;
 IF c.id IS NULL OR p_actor NOT IN(c.user_a,c.user_b) THEN RAISE EXCEPTION '无权查看该会话'; END IF;
 peer:=CASE WHEN c.user_a=p_actor THEN c.user_b ELSE c.user_a END;
 SELECT * INTO u FROM "user" WHERE id=peer;
 SELECT * INTO last_message FROM campus_message WHERE conversation_id=p_id ORDER BY id DESC LIMIT 1;
 SELECT count(*) INTO unread_value FROM campus_message WHERE conversation_id=p_id AND sender_id<>p_actor
  AND id>CASE WHEN c.user_a=p_actor THEN c.a_last_read_id ELSE c.b_last_read_id END;
 RETURN jsonb_build_object('conversationId',p_id,'peerId',peer,'peerName',coalesce(nullif(u.nickname,''),'同学'||peer),'peerAvatar',coalesce(u.avatar_url,''),
  'lastContent',coalesce(last_message.content,''),'lastStatus',coalesce(last_message.status,''),'lastMessageAt',c.last_message_at,'unread',unread_value);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_message(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE actor integer; peer integer; cid text; body jsonb; c campus_conversation; msg campus_message; content_value text; max_id bigint; mid bigint;
BEGIN
 IF p_operation IN('MessageService.create','MessageService.block','MessageService.unblock') THEN
  actor:=(p_args->>0)::integer;body:=p_args->1;
  peer:=CASE WHEN p_operation='MessageService.unblock' THEN (p_args->>1)::integer ELSE (body->>'peerId')::integer END;
  PERFORM campus_require_user(actor);
  IF peer IS NULL OR peer=actor THEN RAISE EXCEPTION '对方账号无效'; END IF;
  IF p_operation='MessageService.unblock' THEN DELETE FROM campus_user_block WHERE blocker_id=actor AND blocked_id=peer;RETURN 'null'; END IF;
  IF NOT EXISTS(SELECT 1 FROM "user" WHERE id=peer) THEN RAISE EXCEPTION '对方账号不存在'; END IF;
  IF p_operation='MessageService.block' THEN
   IF EXISTS(SELECT 1 FROM campus_group_member a JOIN campus_group_member b ON a.group_id=b.group_id JOIN campus_group_order g ON g.id=a.group_id WHERE a.user_id=actor AND b.user_id=peer AND g.status IN('OPEN','READY','ORDERED')) THEN RAISE EXCEPTION '你们还有未结束的拼单，处理完后再拉黑'; END IF;
   INSERT INTO campus_user_block(blocker_id,blocked_id) VALUES(actor,peer) ON CONFLICT(blocker_id,blocked_id) DO NOTHING;RETURN 'null';
  END IF;
  IF EXISTS(SELECT 1 FROM campus_user_block WHERE blocker_id=peer AND blocked_id=actor) THEN RAISE EXCEPTION '对方已屏蔽你，无法发送私信'; END IF;
  IF EXISTS(SELECT 1 FROM campus_user_block WHERE blocker_id=actor AND blocked_id=peer) THEN RAISE EXCEPTION '你已屏蔽对方，解除屏蔽后可发送私信'; END IF;
  IF NOT EXISTS(SELECT 1 FROM campus_group_member a JOIN campus_group_member b ON a.group_id=b.group_id WHERE a.user_id=actor AND b.user_id=peer) THEN RAISE EXCEPTION '仅能与有共同拼单的成员发起私信'; END IF;
  INSERT INTO campus_conversation(id,user_a,user_b) VALUES(gen_random_uuid()::text,least(actor,peer),greatest(actor,peer)) ON CONFLICT(user_a,user_b) DO NOTHING;
  SELECT id INTO cid FROM campus_conversation WHERE user_a=least(actor,peer) AND user_b=greatest(actor,peer);
  RETURN campus_conversation_view(cid,actor);
 END IF;
 actor:=(p_args->>1)::integer;PERFORM campus_require_user(actor);
 IF p_operation='MessageService.recall' THEN
  mid:=(p_args->>0)::bigint;
  SELECT * INTO msg FROM campus_message WHERE id=mid FOR UPDATE;
  IF msg.id IS NULL THEN RAISE EXCEPTION '消息不存在'; END IF;
  IF msg.sender_id<>actor THEN RAISE EXCEPTION '只能撤回自己发送的消息'; END IF;
  IF msg.status<>'SENT' OR (msg.created_at<localtimestamp-interval '2 minutes' OR msg.created_at>localtimestamp) THEN RAISE EXCEPTION '消息已撤回或超过2分钟，不能撤回'; END IF;
  UPDATE campus_message SET content='',status='RECALLED' WHERE id=mid;
  RETURN 'null';
 END IF;
 cid:=p_args->>0;body:=p_args->2;
 SELECT * INTO c FROM campus_conversation WHERE id=cid FOR UPDATE;
 IF c.id IS NULL OR actor NOT IN(c.user_a,c.user_b) THEN RAISE EXCEPTION '无权查看该会话'; END IF;
 peer:=CASE WHEN actor=c.user_a THEN c.user_b ELSE c.user_a END;
 IF p_operation='MessageService.send' THEN
  IF EXISTS(SELECT 1 FROM campus_user_block WHERE blocker_id=peer AND blocked_id=actor) THEN RAISE EXCEPTION '对方已屏蔽你，无法发送私信'; END IF;
  IF EXISTS(SELECT 1 FROM campus_user_block WHERE blocker_id=actor AND blocked_id=peer) THEN RAISE EXCEPTION '你已屏蔽对方，解除屏蔽后可发送私信'; END IF;
  content_value:=btrim(coalesce(body->>'content',''));
  IF length(content_value) NOT BETWEEN 1 AND 500 THEN RAISE EXCEPTION '消息内容需为1至500字'; END IF;
  INSERT INTO campus_message(conversation_id,sender_id,content,status) VALUES(cid,actor,content_value,'SENT') RETURNING * INTO msg;
  UPDATE campus_conversation SET last_message_at=localtimestamp,updated_at=localtimestamp WHERE id=cid;
  RETURN jsonb_build_object('id',msg.id,'senderId',actor,'content',msg.content,'status',msg.status,'createdAt',msg.created_at);
 ELSIF p_operation='MessageService.read' THEN
  SELECT coalesce(max(id),0) INTO max_id FROM campus_message WHERE conversation_id=cid;
  IF c.user_a=actor THEN UPDATE campus_conversation SET a_last_read_id=greatest(a_last_read_id,max_id) WHERE id=cid;
  ELSE UPDATE campus_conversation SET b_last_read_id=greatest(b_last_read_id,max_id) WHERE id=cid;END IF;
  RETURN 'null';
 END IF;
 RAISE EXCEPTION '不支持的私信操作';
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_report(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE gid text; rid text;actor integer;body jsonb; g campus_group_order;b campus_group_bill;s campus_group_bill_share;
 r campus_group_report; op admin; operator_label text;note_value text;status_value text;withdraw boolean;
BEGIN
 IF p_operation='GroupReportService.review' THEN
  rid:=p_args->>0;actor:=(p_args->1->>'id')::integer;body:=p_args->2;
  SELECT * INTO op FROM admin WHERE id=actor AND status<>'禁用';
  IF op.id IS NULL THEN RAISE EXCEPTION '仅平台管理员可以处理举报';END IF;
  SELECT group_id INTO gid FROM campus_group_report WHERE id=rid;
  IF gid IS NULL THEN RAISE EXCEPTION '举报记录不存在';END IF;
  PERFORM id FROM campus_group_order WHERE id=gid FOR UPDATE;
 ELSE
  gid:=p_args->>0;
  IF p_operation='GroupReportService.create' THEN actor:=(p_args->>1)::integer;body:=p_args->2;
  ELSE rid:=p_args->>1;actor:=(p_args->>2)::integer;body:=p_args->3;withdraw:=coalesce((p_args->>4)::boolean,false);END IF;
  g:=campus_lock_group(gid,actor,p_operation='GroupReportService.create');
 END IF;
 IF p_operation='GroupReportService.create' THEN
  IF g.status<>'ORDERED' THEN RAISE EXCEPTION '请在账单发布后、拼单结束前提交举报';END IF;
  SELECT * INTO b FROM campus_group_bill WHERE group_id=gid ORDER BY version DESC LIMIT 1;
  IF b.id IS NULL OR b.version IS DISTINCT FROM (body->>'billVersion')::integer THEN RAISE EXCEPTION '账单已变化，请刷新后重新核对';END IF;
  SELECT * INTO s FROM campus_group_bill_share WHERE bill_id=b.id AND user_id=(body->>'targetId')::integer;
  IF s.user_id IS NULL THEN RAISE EXCEPTION '被举报成员不在本版账单中';END IF;
  IF s.user_id=actor OR s.payable_amount<=0 OR s.received_at IS NOT NULL THEN RAISE EXCEPTION '只能举报尚未核对收到的成员补款';END IF;
  note_value:=btrim(coalesce(body->>'reason',''));IF length(note_value) NOT BETWEEN 1 AND 1000 THEN RAISE EXCEPTION '请填写1至1000字的问题说明或处理意见';END IF;
  SELECT id INTO rid FROM campus_group_report WHERE bill_id=b.id AND target_id=s.user_id AND status IN('PENDING','PROCESSING') LIMIT 1;
  IF rid IS NOT NULL THEN RETURN jsonb_build_object('reportId',rid);END IF;
  rid:=gen_random_uuid()::text;
  SELECT display_name INTO operator_label FROM campus_group_bill_share WHERE bill_id=b.id AND user_id=actor;
  INSERT INTO campus_group_report(id,group_id,shop_name,bill_id,bill_version,reporter_id,reporter_name,target_id,target_name,amount,reason,status,version)
  VALUES(rid,gid,g.shop_name,b.id,b.version,actor,operator_label,s.user_id,s.display_name,s.payable_amount,note_value,'PENDING',1);
  INSERT INTO campus_group_report_event(report_id,actor_id,actor_name,actor_role,action,note) VALUES(rid,actor,operator_label,'USER','SUBMITTED','发起人反映未收到补款。'||note_value);
 ELSE
  SELECT * INTO r FROM campus_group_report WHERE id=rid;
  IF r.id IS NULL THEN RAISE EXCEPTION '举报记录不存在';END IF;
  IF r.version IS DISTINCT FROM (body->>'version')::integer THEN RAISE EXCEPTION '举报已有新进展，请刷新后重试';END IF;
  note_value:=btrim(coalesce(body->>'note',''));IF length(note_value) NOT BETWEEN 1 AND 1000 THEN RAISE EXCEPTION '请填写1至1000字的问题说明或处理意见';END IF;
  IF p_operation='GroupReportService.review' THEN
   status_value:=coalesce(body->>'status','');
   IF NOT((r.status='PENDING' AND status_value='PROCESSING') OR(r.status='PROCESSING' AND status_value IN('RESOLVED','REJECTED'))) THEN RAISE EXCEPTION '请先受理待处理举报，再填写处理结果；已结束举报不能重复处理';END IF;
   operator_label:=coalesce(nullif(op.nickname,''),op.username);
   UPDATE campus_group_report SET status=status_value,operator_id=actor,operator_name=operator_label,resolution=CASE WHEN status_value IN('RESOLVED','REJECTED') THEN note_value ELSE resolution END,version=version+1,updated_at=localtimestamp WHERE id=rid;
   INSERT INTO campus_group_report_event(report_id,actor_id,actor_name,actor_role,action,note) VALUES(rid,actor,operator_label,'ADMIN',status_value,note_value);
  ELSE
   IF r.group_id<>gid OR actor NOT IN(r.reporter_id,r.target_id) THEN RAISE EXCEPTION '仅举报双方可以查看和补充说明';END IF;
   IF r.status NOT IN('PENDING','PROCESSING') THEN RAISE EXCEPTION '该举报已结束，不能继续操作';END IF;
   IF withdraw AND r.reporter_id<>actor THEN RAISE EXCEPTION '仅举报发起人可以撤回';END IF;
   operator_label:=CASE WHEN r.reporter_id=actor THEN r.reporter_name ELSE r.target_name END;
   UPDATE campus_group_report SET status=CASE WHEN withdraw THEN 'WITHDRAWN' ELSE status END,version=version+1,updated_at=localtimestamp WHERE id=rid;
   INSERT INTO campus_group_report_event(report_id,actor_id,actor_name,actor_role,action,note) VALUES(rid,actor,operator_label,'USER',CASE WHEN withdraw THEN 'WITHDRAWN' ELSE 'STATEMENT' END,note_value);
  END IF;
 END IF;
 UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=gid;
 RETURN jsonb_build_object('reportId',rid);
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_notice_view(p_notice jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE SET search_path=public,pg_temp AS $fn$
 SELECT jsonb_build_object('id',p_notice->'id','groupId',p_notice->'group_id','type',p_notice->'event_type','shopName',p_notice->'shop_name',
 'message',CASE p_notice->>'event_type'
 WHEN 'MEMBER_JOINED' THEN coalesce(p_notice->>'actor_name','搭子')||'加入了你的拼单！'
 WHEN 'ORDER_PLACED' THEN '发起人已下单啦！' WHEN 'ORDER_AND_BILL_PUBLISHED' THEN '已下单并发布账单，来确认金额吧！'
 WHEN 'BILL_PUBLISHED' THEN '账单已发布，来确认你的金额吧！' WHEN 'AMOUNT_DISPUTED' THEN coalesce(p_notice->>'actor_name','搭子')||'对账单有疑问，请核对一下。'
 WHEN 'TRANSFER_RECORDED' THEN coalesce(p_notice->>'actor_name','搭子')||'已登记补款，记得核对收款哦！'
 WHEN 'RECEIPT_CONFIRMED' THEN '发起人确认收到你的补款啦！' WHEN 'ORDER_CANCELLED' THEN '这次拼单已取消，点开查看原因。'
 WHEN 'GROUP_COMPLETED' THEN '拼单圆满结束，下次再约！' ELSE '拼单有新动态，点开查看。' END,
 'target',CASE WHEN p_notice->>'event_type' IN('BILL_PUBLISHED','ORDER_AND_BILL_PUBLISHED','AMOUNT_DISPUTED','TRANSFER_RECORDED','RECEIPT_CONFIRMED') THEN 'BILL' ELSE 'DETAIL' END,
 'billVersion',p_notice->'bill_version','createdAt',p_notice->'created_at','readAt',p_notice->'read_at');
$fn$;

CREATE OR REPLACE FUNCTION public.campus_notice_snapshot(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql STABLE SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE actor integer:=(p_args->>0)::integer; number_value bigint:=(p_args->>1)::bigint; cap integer;
 unread_value bigint;latest_id bigint:=0;latest jsonb;items jsonb:='[]';last_id bigint;row_value record;seen integer:=0;more boolean:=false;
BEGIN
 PERFORM campus_require_user(actor);
 SELECT count(*) INTO unread_value FROM campus_group_notification n WHERE recipient_id=actor AND read_at IS NULL AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor);
 SELECT n.id,campus_notice_view(to_jsonb(n)||jsonb_build_object('shop_name',g.shop_name)) INTO latest_id,latest
 FROM campus_group_notification n JOIN campus_group_order g ON g.id=n.group_id WHERE n.recipient_id=actor AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor) ORDER BY n.id DESC LIMIT 1;
 IF p_operation='GroupNotificationService.summary' THEN RETURN jsonb_build_object('unreadCount',unread_value,'latestId',coalesce(latest_id,0),'latest',latest);END IF;
 IF number_value IS NOT NULL AND number_value<=0 THEN RAISE EXCEPTION '消息游标无效';END IF;
 cap:=least(50,greatest(1,coalesce((p_args->>2)::integer,20)));
 FOR row_value IN SELECT n.*,g.shop_name FROM campus_group_notification n JOIN campus_group_order g ON g.id=n.group_id
 WHERE n.recipient_id=actor AND (number_value IS NULL OR n.id<number_value) AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor) ORDER BY n.id DESC LIMIT cap+1 LOOP
  seen:=seen+1;
  IF seen>cap THEN more:=true;ELSE items:=items||jsonb_build_array(campus_notice_view(to_jsonb(row_value)));last_id:=row_value.id;END IF;
 END LOOP;
 RETURN jsonb_build_object('items',items,'nextCursor',CASE WHEN more THEN last_id ELSE NULL END,'unreadCount',unread_value,'latestId',coalesce(latest_id,0));
END $fn$;

CREATE OR REPLACE FUNCTION public.campus_atomic_notice(p_operation text,p_args jsonb,p_extra jsonb) RETURNS jsonb
LANGUAGE plpgsql SET search_path=public,pg_temp SET timezone='Asia/Shanghai' AS $fn$
DECLARE actor integer:=(p_args->>0)::integer; number_value bigint:=(p_args->>1)::bigint;
BEGIN
 PERFORM campus_require_user(actor);
 IF p_operation='GroupNotificationService.read' THEN
  IF number_value IS NULL OR number_value<=0 OR NOT EXISTS(SELECT 1 FROM campus_group_notification n WHERE n.id=number_value AND n.recipient_id=actor AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor)) THEN RAISE EXCEPTION '消息不存在或无权操作';END IF;
  UPDATE campus_group_notification SET read_at=coalesce(read_at,localtimestamp) WHERE id=number_value AND recipient_id=actor;RETURN 'null';
 ELSIF p_operation='GroupNotificationService.readAll' THEN
  IF number_value IS NULL OR number_value<0 THEN RAISE EXCEPTION '请提供当前列表的最新消息编号';END IF;
  UPDATE campus_group_notification n SET read_at=localtimestamp WHERE recipient_id=actor AND read_at IS NULL AND id<=number_value AND EXISTS(SELECT 1 FROM campus_group_member WHERE group_id=n.group_id AND user_id=actor);RETURN 'null';
 END IF;
 RETURN campus_notice_snapshot(p_operation,p_args,p_extra);
END $fn$;

DO $permissions$
DECLARE f record;
BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
 WHERE n.nspname='public' AND p.proname IN('campus_conversation_view','campus_atomic_message','campus_atomic_report','campus_notice_view','campus_notice_snapshot','campus_atomic_notice') LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC',f.signature);
 END LOOP;
END $permissions$;
COMMIT;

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
