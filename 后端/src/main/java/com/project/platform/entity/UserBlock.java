package com.project.platform.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信黑名单。
 */
@Data
public class UserBlock {
    private Long id;
    private Integer blockerId;
    private Integer blockedId;
    private LocalDateTime createdAt;
}
