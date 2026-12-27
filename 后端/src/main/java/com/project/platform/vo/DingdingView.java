package com.project.platform.vo;

import java.time.LocalDateTime;
import java.util.List;

public final class DingdingView {
    private DingdingView() {}
    public record MemberRow(String groupId, String shopName, Integer memberId, String memberName, LocalDateTime joinedAt) {}
    public record Fact(String ref, String kind, String text, LocalDateTime occurredAt, boolean unread,
                       String groupId, String target, Integer billVersion) {}
    public record Snapshot(List<Fact> facts, long unreadCount, LocalDateTime asOf, boolean scoped) {}
    public record Reply(String text, String mode, String notice, List<Fact> sources, LocalDateTime asOf) {}
}
