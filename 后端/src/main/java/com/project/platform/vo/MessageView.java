package com.project.platform.vo;

import java.time.LocalDateTime;

public final class MessageView {
    private MessageView() {}

    public record MessageItem(Long id, Integer senderId, String content, String status,
                              LocalDateTime createdAt) {}

    public record ConversationSummary(String conversationId, Integer peerId, String peerName,
                                      String peerAvatar, String lastContent, String lastStatus,
                                      LocalDateTime lastMessageAt, long unread) {}

    public record BlockedPeer(Integer userId, String displayName, LocalDateTime createdAt) {}

    public record GroupContext(String shopName, String demand, String pickupPoint, String status) {}
}
