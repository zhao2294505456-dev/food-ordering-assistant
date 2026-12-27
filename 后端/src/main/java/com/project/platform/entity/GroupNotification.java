package com.project.platform.entity;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class GroupNotification {
    private Long id;
    private Integer recipientId;
    private String groupId;
    private String eventType;
    private String sourceKey;
    private Integer actorId;
    private String actorName;
    private Integer billVersion;
    private LocalDateTime createdAt;
    private LocalDateTime readAt;
    private String shopName;
}
