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
