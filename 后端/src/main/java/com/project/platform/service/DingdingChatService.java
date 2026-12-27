package com.project.platform.service;

import com.project.platform.dto.DingdingRequest;
import com.project.platform.vo.DingdingView;
import org.springframework.stereotype.Service;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class DingdingChatService {
    private final DingdingFactsService facts;
    private final AssistantModelClient model;
    private final Map<Integer,Window> usage=new HashMap<>();
    private static class Window { long start=System.currentTimeMillis(); int count; boolean busy; }
    public DingdingChatService(DingdingFactsService facts,AssistantModelClient model) { this.facts=facts; this.model=model; }

    public DingdingView.Reply chat(Integer userId,DingdingRequest.Chat body) {
        var request=validate(body);
        var slot=begin(userId);
        try {
            var snapshot=facts.load(userId,request.groupId()); // 权限失败不调用模型，也不伪装成“没有记录”。
            String mode="BASIC",notice="DeepSeek 尚未配置，以下按本站可见记录整理。";
            AssistantModelClient.NotificationSelection selection;
            if(model.configured()) {
                try { selection=model.selectNotifications(request,snapshot); mode="DEEPSEEK"; notice="DeepSeek 理解问题，事实与查看入口由后端校验；查询不会自动标读或执行拼单操作。"; }
                catch(AssistantModelClient.NotificationModelUnavailable error) {
                    selection=basic(request.message(),snapshot);
                    notice="BALANCE".equals(error.reason())?"原 DeepSeek 账户余额不足，以下为本站记录答复；补充余额后下次提问会重新尝试 AI 整理。":"DeepSeek 暂时未能完成整理，已改用本站记录答复。";
                }
                catch(RuntimeException error) { selection=basic(request.message(),snapshot); notice="DeepSeek 暂时未能完成整理，已改用本站记录答复。"; }
            } else selection=basic(request.message(),snapshot);
            var byRef=new LinkedHashMap<String,DingdingView.Fact>();
            snapshot.facts().forEach(f->byRef.put(f.ref(),f));
            var selected=new ArrayList<DingdingView.Fact>();
            Set<String> selectedPeople=new HashSet<>();
            for(String ref:selection.refs()) {
                var fact=byRef.get(ref);
                String identity="PEOPLE".equals(selection.intent()) && ref.endsWith(":joined")?ref.substring(0,ref.length()-":joined".length()):ref;
                if(fact!=null && matches(selection.intent(),fact) && selected.size()<8 && !selected.contains(fact) && selectedPeople.add(identity)) selected.add(fact);
            }
            String answer=answer(selection.intent(),snapshot,selected);
            return new DingdingView.Reply(answer,mode,notice,List.copyOf(selected),snapshot.asOf());
        } finally { synchronized(usage) { slot.busy=false; } }
    }
    private DingdingRequest.Chat validate(DingdingRequest.Chat body) {
        if(body==null || body.message()==null || body.message().trim().isEmpty() || body.message().trim().length()>1000) throw new IllegalArgumentException("请填写1至1000字的问题");
        if(body.groupId()!=null && body.groupId().length()>64) throw new IllegalArgumentException("拼单编号无效");
        if(body.history()!=null) {
            if(body.history().size()>6) throw new IllegalArgumentException("最近对话最多6条");
            for(var turn:body.history()) if(turn==null || !Set.of("user","assistant").contains(turn.role()==null?"":turn.role())
                    || turn.content()==null || turn.content().length()>1500) throw new IllegalArgumentException("对话格式无效");
        }
        return new DingdingRequest.Chat(body.message().trim(),body.groupId()==null || body.groupId().isBlank()?null:body.groupId().trim(),body.history());
    }
    private Window begin(Integer userId) {
        if(userId==null || userId<=0) throw new IllegalArgumentException("请使用用户账号登录");
        synchronized(usage) {
            long now=System.currentTimeMillis(); usage.entrySet().removeIf(e->!e.getValue().busy && now-e.getValue().start>=60000);
            if(!usage.containsKey(userId) && usage.size()>=10000) throw new IllegalArgumentException("盯盯正忙，请稍后再试");
            var slot=usage.computeIfAbsent(userId,k->new Window());
            if(slot.busy) throw new IllegalArgumentException("盯盯正在整理上一条问题，请稍候");
            if(slot.count>=8) throw new IllegalArgumentException("每分钟最多询问8次，请稍后再试");
            slot.count++; slot.busy=true; return slot;
        }
    }
    private AssistantModelClient.NotificationSelection basic(String question,DingdingView.Snapshot snapshot) {
        String intent=question.matches(".*(未读|没看|没读).*" )?"UNREAD":question.matches(".*(补款|转账|收款).*" )?"TRANSFERS":
                question.matches(".*(谁|找我|搭子|加入|拼单的人).*" )?"PEOPLE":"RECENT";
        var refs=snapshot.facts().stream().filter(f->matches(intent,f)).limit(8).map(DingdingView.Fact::ref).toList();
        return new AssistantModelClient.NotificationSelection(intent,refs);
    }
    private boolean matches(String intent,DingdingView.Fact fact) {
        return switch(intent) {
            case "PEOPLE" -> Set.of("MEMBER","JOINED").contains(fact.kind());
            case "UNREAD" -> fact.unread() && !"MEMBER".equals(fact.kind());
            case "TRANSFERS" -> Set.of("TRANSFER","RECEIPT").contains(fact.kind());
            case "RECENT" -> !"MEMBER".equals(fact.kind());
            default -> false;
        };
    }
    private String answer(String intent,DingdingView.Snapshot snapshot,List<DingdingView.Fact> selected) {
        if("HELP".equals(intent)) return "我是盯盯，帮你看谁加入拼单、有哪些未读动态，以及补款登记和收款核对记录。问我“谁找我拼单？”试试吧！";
        if("OTHER".equals(intent)) return "我负责查询你有权查看的站内拼单记录，不会替你加入、发消息或确认付款。其他聊天和找搭子可以问凑凑。";
        String heading=switch(intent) {
            case "PEOPLE" -> "我查到了这些与你一起拼单的记录：";
            case "UNREAD" -> "你"+(snapshot.scoped()?"在本单":"目前")+"有 "+snapshot.unreadCount()+" 条未读拼单动态。";
            case "TRANSFERS" -> "最近的补款登记与收款核对记录如下；登记补款不等于真实到账：";
            default -> "我帮你整理了最近可见的拼单动态：";
        };
        if(selected.isEmpty()) return heading+"\n本次最近记录中没有找到匹配项；可切换到“拼单消息”继续核对。这不代表平台外没有人联系你。";
        StringBuilder text=new StringBuilder(heading);
        for(int i=0;i<selected.size();i++) {
            var fact=selected.get(i);
            text.append("\n").append(i+1).append(". ").append(fact.text());
            if(!"MEMBER".equals(fact.kind()) && fact.occurredAt()!=null) text.append("（").append(fact.occurredAt().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))).append("）");
        }
        return text+"\n仅依据本次可见的最近记录，点下方入口可核对详情。";
    }
}
