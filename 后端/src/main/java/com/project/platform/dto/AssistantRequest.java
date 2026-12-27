package com.project.platform.dto;

import java.math.BigDecimal;
import java.util.List;

public final class AssistantRequest {
    private AssistantRequest() {}
    public record Turn(String role, String content) {}
    public record Chat(String message, String groupId, String shopName, String pickupPoint,
                       Integer gapCents, List<Turn> history) {}
    public record Offer(BigDecimal amount, boolean enabled, int version) {}
}
