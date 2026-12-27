package com.project.platform.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信会话：user_a 恒小于 user_b。
 */
@Data
public class Conversation {
    private String id;
    private Integer userA;
    private Integer userB;
    private Long aLastReadId;
    private Long bLastReadId;
    private LocalDateTime lastMessageAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
