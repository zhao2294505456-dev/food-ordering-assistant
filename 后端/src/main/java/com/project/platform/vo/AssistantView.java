package com.project.platform.vo;

import java.time.LocalDateTime;
import java.util.List;

public final class AssistantView {
    private AssistantView() {}
    public record Candidate(String id, String shopName, String demand, String pickupPoint,
                            int memberCount, LocalDateTime deadline, Integer availableCents,
                            LocalDateTime amountUpdatedAt) {}
    public record Offer(Integer availableCents, boolean enabled, int version) {}
    public record Reply(String text, String mode, String notice, String shopName,
                        String pickupPoint, Integer gapCents, List<Candidate> candidates) {}
}
