package com.project.platform.service;

import com.project.platform.dto.MessageRequest;
import com.project.platform.entity.Conversation;
import com.project.platform.entity.Message;
import com.project.platform.entity.User;
import com.project.platform.entity.UserBlock;
import com.project.platform.mapper.MessageMapper;
import com.project.platform.mapper.UserMapper;
import com.project.platform.vo.MessageView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
public class MessageService {
    private static final int PAGE_SIZE = 30;

    private final MessageMapper mapper;
    private final UserMapper users;
    private final AiReplyService aiReply;

    public MessageService(MessageMapper mapper, UserMapper users, AiReplyService aiReply) { this.mapper = mapper; this.users = users; this.aiReply = aiReply; }

    public List<MessageView.ConversationSummary> conversations(Integer userId) {
        List<MessageView.ConversationSummary> result = new ArrayList<>();
        for (Conversation c : mapper.listConversations(userId)) result.add(summary(c, userId));
        return result;
    }

    public List<MessageView.MessageItem> history(String conversationId, Integer userId, Long beforeId) {
        requireParticipant(conversationId, userId);
        long before = beforeId == null ? Long.MAX_VALUE : beforeId;
        return mapper.messagesBefore(conversationId, before, PAGE_SIZE).stream().map(this::item).toList();
    }

    public List<MessageView.MessageItem> poll(String conversationId, Integer userId, Long afterId) {
        requireParticipant(conversationId, userId);
        return mapper.messagesAfter(conversationId, afterId == null ? 0L : afterId).stream().map(this::item).toList();
    }

    @Transactional
    public MessageView.ConversationSummary create(Integer userId, MessageRequest.CreateConversation request) {
        Integer peerId = requirePeer(userId, request.peerId());
        requireCanMessage(userId, peerId);
        if (mapper.commonGroupCount(userId, peerId) == 0) throw new IllegalArgumentException("仅能与有共同拼单的成员发起私信");
        Conversation existing = findBetween(userId, peerId);
        if (existing != null) return summary(existing, userId);
        Conversation conversation = new Conversation();
        conversation.setId(UUID.randomUUID().toString());
        conversation.setUserA(Math.min(userId, peerId));
        conversation.setUserB(Math.max(userId, peerId));
        mapper.insertConversation(conversation);
        return summary(conversation, userId);
    }

    @Transactional
    public MessageView.MessageItem send(String conversationId, Integer userId, MessageRequest.SendMessage request) {
        Conversation conversation = requireParticipant(conversationId, userId);
        requireCanMessage(userId, peerId(conversation, userId));
        String content = content(request.content());
        Message message = new Message();
        message.setConversationId(conversationId);
        message.setSenderId(userId);
        message.setContent(content);
        message.setStatus("SENT");
        mapper.insertMessage(message);
        mapper.touchConversation(conversationId);
        return item(mapper.findMessage(message.getId()));
    }

    @Transactional
    public void recall(Long messageId, Integer userId) {
        Message message = requireMessage(messageId);
        if (!message.getSenderId().equals(userId)) throw new IllegalArgumentException("只能撤回自己发送的消息");
        if (!"SENT".equals(message.getStatus())) throw new IllegalArgumentException("该消息已撤回");
        // 使用写入 created_at 的数据库时钟，原子校验时限与撤回状态。
        if (mapper.recall(messageId, userId) != 1)
            throw new IllegalArgumentException("消息已撤回或超过2分钟，不能撤回");
    }

    @Transactional
    public void read(String conversationId, Integer userId) {
        Conversation conversation = requireParticipant(conversationId, userId);
        Long maxId = mapper.maxMessageId(conversationId);
        if (conversation.getUserA().equals(userId)) mapper.updateARead(conversationId, maxId);
        else mapper.updateBRead(conversationId, maxId);
    }

    public long unreadCount(Integer userId) { return mapper.totalUnread(userId); }

    public List<MessageView.BlockedPeer> blocks(Integer userId) {
        List<MessageView.BlockedPeer> result = new ArrayList<>();
        for (UserBlock b : mapper.listBlocks(userId)) {
            User peer = users.selectById(b.getBlockedId());
            result.add(new MessageView.BlockedPeer(b.getBlockedId(), displayName(peer, b.getBlockedId()), b.getCreatedAt()));
        }
        return result;
    }

    @Transactional
    public void block(Integer userId, MessageRequest.Block request) {
        Integer peerId = requirePeer(userId, request.peerId());
        if (mapper.unfinishedCommonGroupCount(userId, peerId) > 0)
            throw new IllegalArgumentException("你们还有未结束的拼单，处理完后再拉黑");
        if (mapper.findBlock(userId, peerId) != null) return;
        UserBlock block = new UserBlock();
        block.setBlockerId(userId);
        block.setBlockedId(peerId);
        mapper.insertBlock(block);
    }

    @Transactional
    public void unblock(Integer userId, Integer blockedId) {
        if (blockedId == null || blockedId.equals(userId)) throw new IllegalArgumentException("操作对象无效");
        mapper.deleteBlock(userId, blockedId);
    }

    public List<String> suggest(String conversationId, Integer userId) {
        Conversation conversation = requireParticipant(conversationId, userId);
        Integer peerId = peerId(conversation, userId);
        requireCanMessage(userId, peerId);
        List<Message> recent = new ArrayList<>(mapper.messagesBefore(conversationId, Long.MAX_VALUE, 10));
        Collections.reverse(recent);
        MessageView.GroupContext group = mapper.latestActiveCommonGroup(userId, peerId);
        return aiReply.suggest(userId, buildContext(userId, recent, group));
    }

    private String buildContext(Integer userId, List<Message> recent, MessageView.GroupContext group) {
        StringBuilder sb = new StringBuilder();
        if (group != null) {
            sb.append("当前拼单：门店=").append(group.shopName())
              .append("，需求=").append(group.demand())
              .append("，取餐点=").append(group.pickupPoint())
              .append("，状态=").append(statusText(group.status())).append('\n');
        }
        sb.append("最近对话：\n");
        for (Message m : recent) {
            String who = m.getSenderId().equals(userId) ? "我" : "对方";
            String text = "RECALLED".equals(m.getStatus()) ? "(消息已撤回)" : m.getContent();
            sb.append(who).append('：').append(text).append('\n');
        }
        return sb.toString();
    }

    private String statusText(String status) {
        return switch (status == null ? "" : status) {
            case "OPEN" -> "招募中";
            case "READY" -> "已锁定，待下单";
            case "ORDERED" -> "已下单，待结算";
            case "COMPLETED" -> "已结束";
            default -> status;
        };
    }

    private MessageView.ConversationSummary summary(Conversation c, Integer userId) {
        Integer peerId = peerId(c, userId);
        User peer = users.selectById(peerId);
        Message last = mapper.lastMessage(c.getId());
        long myLastRead = c.getUserA().equals(userId) ? nvl(c.getALastReadId()) : nvl(c.getBLastReadId());
        long unread = mapper.unreadCount(c.getId(), userId, myLastRead);
        return new MessageView.ConversationSummary(c.getId(), peerId, displayName(peer, peerId),
                peer == null || peer.getAvatarUrl() == null ? "" : peer.getAvatarUrl(),
                last == null ? "" : last.getContent(), last == null ? "" : last.getStatus(),
                c.getLastMessageAt(), unread);
    }

    private MessageView.MessageItem item(Message message) {
        return new MessageView.MessageItem(message.getId(), message.getSenderId(), message.getContent(),
                message.getStatus(), message.getCreatedAt());
    }

    private Conversation requireParticipant(String conversationId, Integer userId) {
        Conversation c = mapper.findConversationById(conversationId);
        if (c == null) throw new IllegalArgumentException("会话不存在");
        if (!c.getUserA().equals(userId) && !c.getUserB().equals(userId)) throw new IllegalArgumentException("无权查看该会话");
        return c;
    }

    private Message requireMessage(Long id) {
        Message message = mapper.findMessage(id);
        if (message == null) throw new IllegalArgumentException("消息不存在");
        return message;
    }

    private Integer requirePeer(Integer userId, Integer peerId) {
        if (peerId == null || peerId.equals(userId)) throw new IllegalArgumentException("对方账号无效");
        if (users.selectById(peerId) == null) throw new IllegalArgumentException("对方账号不存在");
        return peerId;
    }

    private void requireCanMessage(Integer userId, Integer peerId) {
        if (mapper.findBlock(peerId, userId) != null) throw new IllegalArgumentException("对方已屏蔽你，无法发送私信");
        if (mapper.findBlock(userId, peerId) != null) throw new IllegalArgumentException("你已屏蔽对方，解除屏蔽后可发送私信");
    }

    private Conversation findBetween(Integer u1, Integer u2) {
        return mapper.findConversation(Math.min(u1, u2), Math.max(u1, u2));
    }

    private Integer peerId(Conversation c, Integer userId) {
        return c.getUserA().equals(userId) ? c.getUserB() : c.getUserA();
    }

    private long nvl(Long value) { return value == null ? 0L : value; }

    private String content(String value) {
        String content = value == null ? "" : value.trim();
        if (content.isEmpty() || content.length() > 500) throw new IllegalArgumentException("消息内容需为1至500字");
        return content;
    }

    private String displayName(User peer, Integer peerId) {
        if (peer != null && peer.getNickname() != null && !peer.getNickname().isBlank()) return peer.getNickname();
        return "同学" + peerId;
    }
}
