package com.project.platform.dto;

public final class MessageRequest {
    private MessageRequest() {}

    public record CreateConversation(Integer peerId) {}
    public record SendMessage(String content) {}
    public record Block(Integer peerId) {}
}
