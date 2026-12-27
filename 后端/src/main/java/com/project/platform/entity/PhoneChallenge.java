package com.project.platform.entity;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
public class PhoneChallenge {
    private String id;
    private String phone;
    private String purpose;
    private Integer actorId;
    private String status;
    private int attempts;
    private String codeHash;
    private LocalDateTime expiresAt;
}
