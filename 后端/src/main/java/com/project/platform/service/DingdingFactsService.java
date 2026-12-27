package com.project.platform.service;

import com.project.platform.mapper.DingdingMapper;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.vo.DingdingView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 先在短事务中取最少必要事实，事务结束后才调用模型。 */
@Service
public class DingdingFactsService {
    private final DingdingMapper facts;
    private final GroupOrderMapper groups;
    private final GroupNotificationService notifications;
    public DingdingFactsService(DingdingMapper facts,GroupOrderMapper groups,GroupNotificationService notifications) {
        this.facts=facts; this.groups=groups; this.notifications=notifications;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public DingdingView.Snapshot load(Integer userId,String groupId) {
        if(userId==null || userId<=0) throw new IllegalArgumentException("请使用用户账号登录");
        if(groupId!=null && (groups.find(groupId)==null || groups.isMember(groupId,userId)==0)) throw new IllegalArgumentException("该拼单暂时无法查看");
        List<DingdingView.Fact> result=new ArrayList<>();
        Map<String,String> memberRefs=new HashMap<>();
        for(var member:facts.members(userId,groupId)) {
            String ref="member:"+result.size();
            memberRefs.put(member.groupId()+":"+member.memberId(),ref);
            result.add(new DingdingView.Fact(ref,"MEMBER",
                member.memberName()+"在"+time(member.joinedAt())+"加入了「"+member.shopName()+"」拼单。",
                member.joinedAt(),false,member.groupId(),"DETAIL",null));
        }
        for(var row:facts.notices(userId,groupId)) {
            var item=notifications.view(row);
            String kind=switch(item.type()) { case "MEMBER_JOINED" -> "JOINED"; case "TRANSFER_RECORDED" -> "TRANSFER"; case "RECEIPT_CONFIRMED" -> "RECEIPT"; default -> "NOTICE"; };
            String ref="notice:"+item.id();
            String memberRef=memberRefs.get(row.getGroupId()+":"+row.getActorId());
            if("JOINED".equals(kind) && memberRef!=null) ref=memberRef+":joined";
            result.add(new DingdingView.Fact(ref,kind,
                "「"+item.shopName()+"」"+item.message(),item.createdAt(),item.readAt()==null,item.groupId(),item.target(),item.billVersion()));
        }
        return new DingdingView.Snapshot(List.copyOf(result),facts.unread(userId,groupId),CampusClock.now(),groupId!=null);
    }
    private String time(java.time.LocalDateTime value) { return value==null?"此前":value.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")); }
}
