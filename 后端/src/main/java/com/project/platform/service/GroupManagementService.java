package com.project.platform.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupOrderMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;

/** 发单管理独立边界。所有写操作先取得现有订单行锁。 */
@Service
public class GroupManagementService {
    public record Publication(Long expectedVersion, String shopName, String demand, String pickupPoint,
                              String meituanUrl, String taobaoUrl,
                              @com.fasterxml.jackson.annotation.JsonFormat(pattern="yyyy-MM-dd'T'HH:mm:ss") LocalDateTime deadline) {}
    public record Action(Long expectedVersion, String reason, Boolean acknowledgedExternal, Boolean cancelAndHide) {}
    public record Confirmation(Long expectedRevision) {}
    @org.springframework.beans.factory.annotation.Value("${campus.database.postgresql:false}")
    private boolean postgres;
    private String confirmationSql() {
        String insert = "INSERT INTO campus_group_publication_confirmation(group_id,user_id,revision) VALUES (?,?,?) ";
        return insert + (postgres
            ? "ON CONFLICT (group_id,user_id) DO UPDATE SET revision=EXCLUDED.revision,confirmed_at=CURRENT_TIMESTAMP"
            : "ON DUPLICATE KEY UPDATE revision=VALUES(revision),confirmed_at=CURRENT_TIMESTAMP");
    }
    private final JdbcTemplate db;
    private final GroupOrderMapper orders;
    private final ObjectMapper json;
    private final GroupIntegrationAdapter integration;
    private final GroupNotificationService notifications;
    public GroupManagementService(JdbcTemplate db, GroupOrderMapper orders, ObjectMapper json, GroupIntegrationAdapter integration, GroupNotificationService notifications) {
        this.db=db; this.orders=orders; this.json=json; this.integration=integration; this.notifications=notifications;
    }
    public void initialize(String id) {
        db.update("INSERT INTO campus_group_management(group_id) VALUES (?)", id);
    }
    private Map<String,Object> state(String id) {
        var rows=db.queryForList("SELECT * FROM campus_group_management WHERE group_id=?",id);
        if(rows.isEmpty()) throw new IllegalArgumentException("发单管理尚未迁移，请联系管理员执行增量迁移");
        return rows.get(0);
    }
    private long value(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private boolean bool(Map<String,Object> row,String key) {
        Object v=row.get(key); return v instanceof Boolean b ? b : ((Number)v).intValue()!=0;
    }
    private GroupOrder member(String id,int actor, boolean lock) {
        GroupOrder g=lock ? orders.lock(id) : orders.find(id);
        if(g==null || orders.isMember(id,actor)==0) throw new IllegalArgumentException("拼单不存在或无权访问");
        return g;
    }
    private void owner(GroupOrder g,int actor) {
        if(!Objects.equals(g.getOwnerId(),actor)) throw new IllegalArgumentException("仅发起人可以管理拼单");
    }
    public boolean paused(String id) { return bool(state(id),"recruitment_paused"); }
    public void bump(String id) { db.update("UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=?",id); }
    public void requireVersion(String id,Long version) {
        if(version==null || version.longValue()!=value(state(id),"management_version"))
            throw new IllegalArgumentException("拼单已更新或客户端版本过旧，请刷新后重新编辑");
    }
    public void memberJoined(String id,int actor) {
        long rev=value(state(id),"publication_revision");
        db.update(confirmationSql(),id,actor,rev);
        bump(id);
    }
    public void requireConfirmed(String id) {
        long rev=value(state(id),"publication_revision");
        if(rev==0) return;
        Integer pending=db.queryForObject("SELECT COUNT(*) FROM campus_group_active_member m LEFT JOIN campus_group_publication_confirmation c ON c.group_id=m.group_id AND c.user_id=m.user_id WHERE m.group_id=? AND (c.revision IS NULL OR c.revision<>?)",Integer.class,id,rev);
        if(pending!=null && pending>0) throw new IllegalArgumentException("拼单信息发生重大变更，请等待所有成员重新确认");
    }
    public void checkoutChanged(String id, GroupOrder group, int actor, String mt, String tb) {
        if(Objects.equals(group.getMeituanUrl(),mt) && Objects.equals(group.getTaobaoUrl(),tb)) return;
        if(!"OPEN".equals(group.getStatus())) throw new IllegalArgumentException("锁单后不能修改店铺链接，请先与成员确认");
        long before=value(state(id),"management_version");
        db.update("UPDATE campus_group_management SET publication_revision=publication_revision+1 WHERE group_id=?",id);
        long rev=value(state(id),"publication_revision");
        db.update(confirmationSql(),id,actor,rev);
        event(id,actor,"PUBLICATION_EDITED",before,"店铺链接已变更，成员需重新确认");
    }
    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> view(String id,int actor) {
        GroupOrder group=member(id,actor,false); Map<String,Object> row=state(id);
        long rev=value(row,"publication_revision");
        Integer pending=rev==0 ? 0 : db.queryForObject("SELECT COUNT(*) FROM campus_group_active_member m LEFT JOIN campus_group_publication_confirmation c ON c.group_id=m.group_id AND c.user_id=m.user_id WHERE m.group_id=? AND (c.revision IS NULL OR c.revision<>?)",Integer.class,id,rev);
        Integer confirmed=rev==0 ? 1 : db.queryForObject("SELECT COUNT(*) FROM campus_group_publication_confirmation WHERE group_id=? AND user_id=? AND revision=?",Integer.class,id,actor,rev);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("version",value(row,"management_version")); result.put("revision",rev);
        result.put("recruitmentPaused",bool(row,"recruitment_paused"));
        result.put("hiddenForOwner",Objects.equals(group.getOwnerId(),actor) && row.get("owner_hidden_at")!=null);
        result.put("pendingConfirmations",pending); result.put("confirmedByMe",confirmed!=null && confirmed>0);
        result.put("expired","OPEN".equals(group.getStatus()) && group.getDeadline()!=null && !group.getDeadline().isAfter(CampusClock.now()));
        result.put("cancelReason",row.get("cancel_reason")); result.put("canceledAt",row.get("canceled_at"));
        Map<String,Object> publication=new LinkedHashMap<>();
        publication.put("shopName",group.getShopName()); publication.put("demand",group.getDemand());
        publication.put("pickupPoint",group.getPickupPoint()); publication.put("deadline",group.getDeadline());
        publication.put("meituanUrl",group.getMeituanUrl()); publication.put("taobaoUrl",group.getTaobaoUrl());
        result.put("publication",publication);
        List<String> actions=new ArrayList<>();
        if("OPEN".equals(group.getStatus()) && (confirmed==null || confirmed==0)) actions.add("confirm");
        if(Objects.equals(group.getOwnerId(),actor)) {
            boolean open="OPEN".equals(group.getStatus());
            boolean ownerHidden=row.get("owner_hidden_at")!=null;
            boolean noIssues=activeReports(id)==0;
            if(open) {
                actions.add("publication");
                if(bool(row,"recruitment_paused")) {
                    if(group.getDeadline()==null || group.getDeadline().isAfter(CampusClock.now())) actions.add("resume");
                } else if(noIssues) actions.add("pause");
            }
            Integer bills=db.queryForObject("SELECT COUNT(*) FROM campus_group_bill WHERE group_id=?",Integer.class,id);
            boolean canCancel=(open || "READY".equals(group.getStatus())) && noIssues && bills!=null && bills==0
                    && group.getActualAmount()==null && group.getOrderedPlatform()==null;
            if(canCancel) actions.add("cancel");
            if(ownerHidden && noIssues && List.of("CANCELLED","COMPLETED").contains(group.getStatus())) actions.add("restore");
            else if(noIssues && (List.of("CANCELLED","COMPLETED").contains(group.getStatus()) ||
                    (canCancel && open && orders.members(id).size()==1))) actions.add("hide");
        }
        if(!Objects.equals(group.getOwnerId(),actor) && "OPEN".equals(group.getStatus())
                && group.getActualAmount()==null && group.getOrderedPlatform()==null
                && db.queryForObject("SELECT COUNT(*) FROM campus_group_bill WHERE group_id=?",Integer.class,id)==0
                && db.queryForObject("SELECT COUNT(*) FROM campus_group_report WHERE group_id=? AND status IN ('PENDING','PROCESSING')",Integer.class,id)==0)
            actions.add("leave");
        result.put("availableActions",actions);
        return result;
    }
    public Map<String,Object> list(String scope,int actor,int limit,String cursor) {
        if(!List.of("created","joined","hidden").contains(scope) || limit<1 || limit>50) throw new IllegalArgumentException("列表范围或分页大小无效");
        String filter=switch(scope) {
            case "created" -> "g.owner_id=? AND gm.owner_hidden_at IS NULL";
            case "joined" -> "g.owner_id<>? AND EXISTS (SELECT 1 FROM campus_group_active_member x WHERE x.group_id=g.id AND x.user_id=?)";
            default -> "g.owner_id=? AND gm.owner_hidden_at IS NOT NULL";
        };
        List<Object> args=new ArrayList<>(); args.add(actor); if("joined".equals(scope)) args.add(actor);
        String after="";
        if(cursor!=null && !cursor.isBlank()) {
            try {
                String raw=new String(Base64.getUrlDecoder().decode(cursor),StandardCharsets.UTF_8);
                String[] parts=raw.split("\\|",-1);
                if(parts.length!=4 || !scope.equals(parts[0]) || actor!=Integer.parseInt(parts[1])) throw new IllegalArgumentException();
                LocalDateTime created=LocalDateTime.parse(parts[2]); UUID.fromString(parts[3]);
                after=" AND (g.created_at<? OR (g.created_at=? AND g.id<?))";
                args.add(created); args.add(created); args.add(parts[3]);
            } catch(Exception e) { throw new IllegalArgumentException("分页游标无效，请重新加载"); }
        }
        args.add(limit+1);
        String sql="SELECT g.id,g.owner_id AS ownerId,COALESCE(NULLIF(u.nickname,''),CONCAT('同学',g.owner_id)) AS ownerName, " +
                "g.shop_name AS shopName,g.demand,g.pickup_point AS pickupPoint,g.status, " +
                "(SELECT COUNT(*) FROM campus_group_active_member mm WHERE mm.group_id=g.id) AS memberCount, " +
                "g.status='OPEN' AND p.deadline IS NOT NULL AND p.deadline<=DATE_ADD(UTC_TIMESTAMP(),INTERVAL 8 HOUR) AS expired, " +
                "g.created_at AS createdAt,p.deadline FROM campus_group_order g " +
                "JOIN campus_group_management gm ON gm.group_id=g.id LEFT JOIN `user` u ON u.id=g.owner_id " +
                "LEFT JOIN campus_group_plan p ON p.group_id=g.id WHERE "+filter+after+" ORDER BY g.created_at DESC,g.id DESC LIMIT ?";
        if (postgres) {
            sql=sql.replace('`', '"').replace("DATE_ADD(UTC_TIMESTAMP(),INTERVAL 8 HOUR)", "(CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai')");
            for (String alias : List.of("ownerId","ownerName","shopName","pickupPoint","memberCount","createdAt"))
                sql=sql.replace("AS "+alias, "AS \""+alias+"\"");
        }
        List<Map<String,Object>> found=db.queryForList(sql,args.toArray());
        boolean more=found.size()>limit;
        List<Map<String,Object>> items=new ArrayList<>(found.subList(0,Math.min(limit,found.size())));
        // MySQL 计算列通常返回整数，列表契约与详情统一为 JSON 布尔值。
        for (var item : items) item.put("expired", bool(item, "expired"));
        String next=null;
        if(more) {
            Map<String,Object> last=items.get(items.size()-1);
            Object createdAt=last.get("createdAt");
            LocalDateTime time=createdAt instanceof LocalDateTime value ? value : ((java.sql.Timestamp)createdAt).toLocalDateTime();
            next=Base64.getUrlEncoder().withoutPadding().encodeToString((scope+"|"+actor+"|"+time+"|"+last.get("id")).getBytes(StandardCharsets.UTF_8));
        }
        Map<String,Object> result=new LinkedHashMap<>(); result.put("items",items); result.put("nextCursor",next); result.put("hasMore",more); return result;
    }
    private String digest(String action,String id,Object body) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((action+"\n"+id+"\n"+json.writeValueAsString(body)).getBytes(StandardCharsets.UTF_8))); }
        catch(Exception e) { throw new IllegalStateException("无法计算请求摘要",e); }
    }
    /** 退出只改变有效参与状态；原成员、餐品和操作历史均保留。 */
    @Transactional
    public Map<String,Object> leave(String id,int actor,String key,Long expectedVersion) {
        try { if(key==null || !UUID.fromString(key).toString().equalsIgnoreCase(key)) throw new IllegalArgumentException(); }
        catch(Exception e) { throw new IllegalArgumentException("请提供有效的幂等请求编号"); }
        GroupOrder group=orders.lock(id);
        if(group==null || db.queryForObject("SELECT COUNT(*) FROM campus_group_member WHERE group_id=? AND user_id=?",Integer.class,id,actor)==0)
            throw new IllegalArgumentException("拼单不存在或无权访问");
        if(Objects.equals(group.getOwnerId(),actor)) throw new IllegalArgumentException("发起人不能退出，请使用取消拼单");
        String hash=digest("leave",id,expectedVersion);
        var previous=db.queryForList("SELECT request_hash,response_json FROM campus_group_management_idempotency WHERE actor_id=? AND request_key=?",actor,key);
        if(!previous.isEmpty()) {
            if(!hash.equals(previous.get(0).get("request_hash"))) throw new IllegalArgumentException("幂等请求编号已用于其他操作");
            try { return json.readValue((String)previous.get(0).get("response_json"),new TypeReference<>() {}); }
            catch(Exception e) { throw new IllegalStateException("幂等结果读取失败",e); }
        }
        if(orders.isMember(id,actor)==0) throw new IllegalArgumentException("你已退出该拼单");
        if(!"OPEN".equals(group.getStatus()) || group.getActualAmount()!=null || group.getOrderedPlatform()!=null
                || db.queryForObject("SELECT COUNT(*) FROM campus_group_bill WHERE group_id=?",Integer.class,id)!=0)
            throw new IllegalArgumentException("清单已确认或已有账单，不能自行退出，请联系发起人处理");
        if(db.queryForObject("SELECT COUNT(*) FROM campus_group_report WHERE group_id=? AND status IN ('PENDING','PROCESSING')",Integer.class,id)!=0)
            throw new IllegalArgumentException("存在待处理举报，暂不能退出，请先联系平台处理");
        long before=value(state(id),"management_version");
        if(expectedVersion==null || expectedVersion!=before) throw new IllegalArgumentException("拼单已更新，请刷新并重新确认");
        LocalDateTime leftAt=CampusClock.now();
        db.update("UPDATE campus_group_selection SET withdrawn_at=?,version=version+1 WHERE group_id=? AND user_id=? AND withdrawn_at IS NULL",leftAt,id,actor);
        db.update("UPDATE campus_group_member SET left_at=? WHERE group_id=? AND user_id=? AND left_at IS NULL",leftAt,id,actor);
        event(id,actor,"MEMBER_LEFT",before,"成员自行退出；餐品已撤回，原记录保留");
        Map<String,Object> response=Map.of("groupId",id,"left",true,"version",before+1);
        try { db.update("INSERT INTO campus_group_management_idempotency(actor_id,request_key,request_hash,response_json) VALUES (?,?,?,?)",actor,key,hash,json.writeValueAsString(response)); }
        catch(DataIntegrityViolationException e) { throw new IllegalArgumentException("幂等请求编号已使用，请刷新后重试"); }
        catch(Exception e) { throw new IllegalStateException("无法保存退出结果",e); }
        return response;
    }
    @FunctionalInterface private interface Change { void apply(GroupOrder group,Map<String,Object> state); }
    private Map<String,Object> mutate(String id,int actor,String key,String action,Object body,Long expected,boolean ownerOnly,Change change) {
        try { if(key==null || !UUID.fromString(key).toString().equalsIgnoreCase(key)) throw new IllegalArgumentException(); }
        catch(Exception e) { throw new IllegalArgumentException("请提供有效的幂等请求编号"); }
        GroupOrder group=member(id,actor,true); if(ownerOnly) owner(group,actor);
        String hash=digest(action,id,body);
        var previous=db.queryForList("SELECT request_hash,response_json FROM campus_group_management_idempotency WHERE actor_id=? AND request_key=?",actor,key);
        if(!previous.isEmpty()) {
            var old=previous.get(0);
            if(!hash.equals(old.get("request_hash"))) throw new IllegalArgumentException("幂等请求编号已用于其他操作");
            try { return json.readValue((String)old.get("response_json"),new TypeReference<>() {}); }
            catch(Exception e) { throw new IllegalStateException("幂等结果读取失败",e); }
        }
        Map<String,Object> row=state(id); long before=value(row,"management_version");
        if(expected==null || expected!=before) throw new IllegalArgumentException("拼单已更新，请刷新并重新确认");
        change.apply(group,row);
        Map<String,Object> response=view(id,actor);
        try { db.update("INSERT INTO campus_group_management_idempotency(actor_id,request_key,request_hash,response_json) VALUES (?,?,?,?)",actor,key,hash,json.writeValueAsString(response)); }
        catch(DataIntegrityViolationException e) { throw new IllegalArgumentException("幂等请求编号已使用，请刷新后重试"); }
        catch(org.springframework.dao.PessimisticLockingFailureException e) { throw e; }
        catch(Exception e) { throw new IllegalStateException("无法保存请求结果",e); }
        return response;
    }
    private void event(String id,int actor,String action,long before,String note) {
        db.update("UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=?",id);
        db.update("INSERT INTO campus_group_management_event(group_id,actor_id,action,before_version,after_version,note) VALUES (?,?,?,?,?,?)",id,actor,action,before,before+1,note);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
            @Override public void afterCommit() {
                try { integration.afterCommittedChange(id,action); }
                catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(GroupManagementService.class).warn("拼单集成适配器未完成回调，业务事务已提交",e); }
            }
        });
    }
    private String required(String s,int max,String name) {
        if(s==null || s.trim().isEmpty() || s.trim().length()>max) throw new IllegalArgumentException(name+"长度无效");
        return s.trim();
    }
    private void requireOpen(GroupOrder g) { if(!"OPEN".equals(g.getStatus())) throw new IllegalArgumentException("当前状态不允许修改发单"); }
    @Transactional
    public Map<String,Object> publication(String id,int actor,String key,Publication body) {
        if(body==null) throw new IllegalArgumentException("缺少发布内容");
        return mutate(id,actor,key,"publication",body,body.expectedVersion(),true,(g,row)->{
            requireOpen(g);
            String shop=required(body.shopName(),80,"店名"), demand=required(body.demand(),1000,"需求"), pickup=required(body.pickupPoint(),120,"取餐点");
            if(body.meituanUrl()==null || body.taobaoUrl()==null) throw new IllegalArgumentException("请完整提交店铺链接字段");
            String mt=CheckoutLinkValidator.normalize(body.meituanUrl(),"meituan"), tb=CheckoutLinkValidator.normalize(body.taobaoUrl(),"taobao");
            if(body.deadline()!=null && !body.deadline().isAfter(CampusClock.now())) throw new IllegalArgumentException("截止时间需晚于当前时间");
            if(Objects.equals(g.getShopName(),shop)&&Objects.equals(g.getDemand(),demand)&&Objects.equals(g.getPickupPoint(),pickup)&&Objects.equals(g.getMeituanUrl(),mt)&&Objects.equals(g.getTaobaoUrl(),tb)&&Objects.equals(g.getDeadline(),body.deadline())) return;
            if(!Objects.equals(g.getPickupPoint(),pickup)) {
                db.update("UPDATE campus_group_order SET shop_name=?,demand=?,pickup_point=?,pickup_lat=NULL,pickup_lng=NULL,meituan_url=?,taobao_url=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",shop,demand,pickup,mt,tb,id);
            } else {
                db.update("UPDATE campus_group_order SET shop_name=?,demand=?,pickup_point=?,meituan_url=?,taobao_url=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",shop,demand,pickup,mt,tb,id);
            }
            db.update("INSERT INTO campus_group_plan(group_id,deadline) VALUES (?,?) " + (postgres ? "ON CONFLICT (group_id) DO UPDATE SET deadline=EXCLUDED.deadline" : "ON DUPLICATE KEY UPDATE deadline=VALUES(deadline)"),id,body.deadline());
            db.update("UPDATE campus_group_management SET publication_revision=publication_revision+1 WHERE group_id=?",id);
            long rev=value(state(id),"publication_revision");
            db.update(confirmationSql(),id,actor,rev);
            event(id,actor,"PUBLICATION_EDITED",value(row,"management_version"),"发布信息已变更，成员需重新确认");
        });
    }
    @Transactional
    public Map<String,Object> action(String id,int actor,String key,String action,Action body) {
        if(body==null) throw new IllegalArgumentException("缺少操作内容");
        return mutate(id,actor,key,action,body,body.expectedVersion(),true,(g,row)->{
            long before=value(row,"management_version");
            switch(action) {
                case "pause" -> { requireOpen(g); if(activeReports(id)>0) throw new IllegalArgumentException("存在待处理举报，不能中止招募"); if(bool(row,"recruitment_paused")) return; db.update("UPDATE campus_group_management SET recruitment_paused=TRUE WHERE group_id=?",id); event(id,actor,"RECRUITMENT_PAUSED",before,""); }
                case "resume" -> { requireOpen(g); if(g.getDeadline()!=null && !g.getDeadline().isAfter(CampusClock.now())) throw new IllegalArgumentException("已过截止时间，请先延长截止时间"); if(!bool(row,"recruitment_paused")) return; db.update("UPDATE campus_group_management SET recruitment_paused=FALSE WHERE group_id=?",id); event(id,actor,"RECRUITMENT_RESUMED",before,""); }
                case "cancel" -> cancel(id,actor,g,row,body);
                case "hide" -> {
                    if("OPEN".equals(g.getStatus()) && Boolean.TRUE.equals(body.cancelAndHide()) && orders.members(id).size()==1) { cancel(id,actor,g,row,body); row=state(id); before=value(row,"management_version"); }
                    else if(!List.of("CANCELLED","COMPLETED").contains(g.getStatus())) throw new IllegalArgumentException("请先结束拼单，再从列表移除");
                    if(activeReports(id)>0) throw new IllegalArgumentException("存在待处理举报，不能移除");
                    if(row.get("owner_hidden_at")!=null) return;
                    db.update("UPDATE campus_group_management SET owner_hidden_at=CURRENT_TIMESTAMP WHERE group_id=?",id); event(id,actor,"OWNER_HIDDEN",before,"");
                }
                case "restore" -> { if(!List.of("CANCELLED","COMPLETED").contains(g.getStatus())) throw new IllegalArgumentException("当前状态不能恢复显示"); if(activeReports(id)>0) throw new IllegalArgumentException("存在待处理举报，不能恢复显示"); if(row.get("owner_hidden_at")==null) return; db.update("UPDATE campus_group_management SET owner_hidden_at=NULL WHERE group_id=?",id); event(id,actor,"OWNER_RESTORED",before,""); }
                default -> throw new IllegalArgumentException("不支持该操作");
            }
        });
    }
    private int activeReports(String id) { return db.queryForObject("SELECT COUNT(*) FROM campus_group_report WHERE group_id=? AND status IN ('PENDING','PROCESSING')",Integer.class,id); }
    private void cancel(String id,int actor,GroupOrder g,Map<String,Object> row,Action body) {
        if("ORDERED".equals(g.getStatus())) throw new IllegalArgumentException("存在下单记录，不能直接取消");
        if(!List.of("OPEN","READY").contains(g.getStatus())) throw new IllegalArgumentException("当前拼单已结束，不能再次取消");
        Integer bills=db.queryForObject("SELECT COUNT(*) FROM campus_group_bill WHERE group_id=?",Integer.class,id);
        if(activeReports(id)>0) throw new IllegalArgumentException("存在待处理举报，不能直接取消");
        if((bills!=null && bills>0)||g.getOrderedPlatform()!=null||g.getActualAmount()!=null) throw new IllegalArgumentException("存在下单或账单记录，不能直接取消");
        String reason=required(body.reason(),200,"取消原因");
        if(!Boolean.TRUE.equals(body.acknowledgedExternal())) throw new IllegalArgumentException("请确认已自行核实外部订单及款项");
        db.update("UPDATE campus_group_order SET status='CANCELLED',updated_at=CURRENT_TIMESTAMP WHERE id=?",id);
        db.update("UPDATE campus_group_management SET recruitment_paused=TRUE,canceled_at=?,cancel_reason=? WHERE group_id=?",CampusClock.now(),reason,id);
        event(id,actor,"ORDER_CANCELLED",value(row,"management_version"),reason);
        notifications.cancelled(g,actor);
    }
    @Transactional
    public Map<String,Object> confirm(String id,int actor,String key,Confirmation body) {
        if(body==null || body.expectedRevision()==null) throw new IllegalArgumentException("缺少确认版本");
        member(id,actor,true);
        Map<String,Object> row=state(id); long revision=value(row,"publication_revision");
        return mutate(id,actor,key,"confirm",body,value(row,"management_version"),false,(ignored,current)->{
            if(!"OPEN".equals(ignored.getStatus())) throw new IllegalArgumentException("当前状态不能确认发布信息");
            if(body.expectedRevision()!=revision) throw new IllegalArgumentException("发布信息已更新，请重新查看");
            Integer n=db.queryForObject("SELECT COUNT(*) FROM campus_group_publication_confirmation WHERE group_id=? AND user_id=? AND revision=?",Integer.class,id,actor,revision);
            if(n!=null && n>0) return;
            db.update(confirmationSql(),id,actor,revision);
            event(id,actor,"PUBLICATION_CONFIRMED",value(current,"management_version"),"");
        });
    }
}
