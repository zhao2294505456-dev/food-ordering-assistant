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
