package com.project.platform.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信消息。
 */
@Data
public class Message {
    private Long id;
    private String conversationId;
    private Integer senderId;
    private String content;
    private String status;
    private LocalDateTime createdAt;
}
