package com.project.platform.service;

import com.project.platform.entity.*;
import com.project.platform.mapper.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class GroupNotificationService {
    public record Item(Long id, String groupId, String type, String shopName, String message,
                       String target, Integer billVersion, LocalDateTime createdAt, LocalDateTime readAt) {}
    public record Summary(long unreadCount, long latestId, Item latest) {}
    public record Page(List<Item> items, Long nextCursor, long unreadCount, long latestId) {}
    private final GroupNotificationMapper messages;
    private final GroupOrderMapper groups;

    public GroupNotificationService(GroupNotificationMapper messages, GroupOrderMapper groups) {
        this.messages=messages; this.groups=groups;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void joined(GroupOrder group, Integer actor) {
        emit(group, actor, group.getOwnerId(), "MEMBER_JOINED", "join:"+group.getId()+":"+actor, null, actorName(group,actor));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void ordered(GroupOrder group, Integer actor) {
        broadcast(group,actor,"ORDER_PLACED","ordered:"+group.getId(),null,"");
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void cancelled(GroupOrder group, Integer actor) {
        broadcast(group,actor,"ORDER_CANCELLED","cancel:"+group.getId(),null,"");
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void billPublished(GroupOrder group, GroupBillEvent event, boolean justOrdered) {
        broadcast(group,event.getActorId(),justOrdered ? "ORDER_AND_BILL_PUBLISHED" : "BILL_PUBLISHED",
                eventKey(event),event.getBillVersion(),"");
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void billAction(GroupOrder group, GroupBillEvent event) {
        String key=eventKey(event);
        switch(event.getAction()) {
            case "AMOUNT_DISPUTED", "TRANSFER_RECORDED" -> emit(group,event.getActorId(),group.getOwnerId(),
                    event.getAction(),key,event.getBillVersion(),event.getActorName());
            case "RECEIPT_CONFIRMED" -> emit(group,event.getActorId(),event.getTargetId(),event.getAction(),key,event.getBillVersion(),"");
            case "GROUP_COMPLETED" -> broadcast(group,event.getActorId(),event.getAction(),key,event.getBillVersion(),"");
            default -> { /* 金额确认、未收到补款不产生成功提醒。 */ }
        }
    }

    private String eventKey(GroupBillEvent event) {
        if (event.getId()==null) throw new IllegalStateException("账单事件未生成主键，不能记录提醒");
        return "bill-event:"+event.getId();
    }
    private String actorName(GroupOrder group,Integer actor) {
        return groups.members(group.getId()).stream().filter(m->m.userId().equals(actor)).map(m->m.displayName()).findFirst().orElse("搭子");
    }
    private void broadcast(GroupOrder group,Integer actor,String type,String key,Integer version,String name) {
        for(var member:groups.members(group.getId())) emit(group,actor,member.userId(),type,key,version,name);
    }
    private void emit(GroupOrder group,Integer actor,Integer recipient,String type,String key,Integer version,String name) {
        if (recipient==null || recipient.equals(actor)) return;
        GroupNotification row=new GroupNotification();
        row.setGroupId(group.getId()); row.setRecipientId(recipient); row.setActorId(actor);
        row.setEventType(type); row.setSourceKey(key); row.setBillVersion(version);
        String safeName=name==null || name.isBlank() ? "搭子" : name;
        row.setActorName(safeName.substring(0,Math.min(50,safeName.length())));
        messages.insert(row);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Summary summary(Integer userId) {
        requireUser(userId);
        var latest=messages.list(userId,null,1);
        return new Summary(messages.unread(userId),latest.isEmpty()?0:latest.get(0).getId(),latest.isEmpty()?null:view(latest.get(0)));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page list(Integer userId,Long beforeId,Integer requestedLimit) {
        requireUser(userId);
        if(beforeId!=null && beforeId<=0) throw new IllegalArgumentException("消息游标无效");
        int limit=requestedLimit==null?20:Math.min(50,Math.max(1,requestedLimit));
        var rows=messages.list(userId,beforeId,limit+1);
        boolean more=rows.size()>limit;
        var page=rows.subList(0,Math.min(limit,rows.size()));
        var summary=summary(userId);
        return new Page(page.stream().map(this::view).toList(),more?page.get(page.size()-1).getId():null,summary.unreadCount(),summary.latestId());
    }
    @Transactional
    public void read(Integer userId,Long id) {
        requireUser(userId);
        if(id==null || id<=0 || messages.owned(userId,id)==null) throw new IllegalArgumentException("消息不存在或无权操作");
        messages.read(userId,id);
    }
    @Transactional
    public void readAll(Integer userId,Long throughId) {
        requireUser(userId);
        if(throughId==null || throughId<0) throw new IllegalArgumentException("请提供当前列表的最新消息编号");
        messages.readAll(userId,throughId);
    }
    private void requireUser(Integer userId) {
        if(userId==null || userId<=0) throw new IllegalArgumentException("请使用用户账号登录");
    }
    Item view(GroupNotification row) {
        String actor=row.getActorName();
        String text=switch(row.getEventType()) {
            case "MEMBER_JOINED" -> actor+"加入了你的拼单！";
            case "ORDER_PLACED" -> "发起人已下单啦！";
            case "ORDER_AND_BILL_PUBLISHED" -> "已下单并发布账单，来确认金额吧！";
            case "BILL_PUBLISHED" -> "账单已发布，来确认你的金额吧！";
            case "AMOUNT_DISPUTED" -> actor+"对账单有疑问，请核对一下。";
            case "TRANSFER_RECORDED" -> actor+"已登记补款，记得核对收款哦！";
            case "RECEIPT_CONFIRMED" -> "发起人确认收到你的补款啦！";
            case "ORDER_CANCELLED" -> "这次拼单已取消，点开查看原因。";
            case "GROUP_COMPLETED" -> "拼单圆满结束，下次再约！";
            default -> "拼单有新动态，点开查看。";
        };
        boolean bill=Set.of("BILL_PUBLISHED","ORDER_AND_BILL_PUBLISHED","AMOUNT_DISPUTED","TRANSFER_RECORDED","RECEIPT_CONFIRMED").contains(row.getEventType());
        return new Item(row.getId(),row.getGroupId(),row.getEventType(),row.getShopName(),text,bill?"BILL":"DETAIL",row.getBillVersion(),row.getCreatedAt(),row.getReadAt());
    }
}
