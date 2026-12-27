package com.project.platform.vo;

import com.project.platform.entity.GroupOrder;
import com.project.platform.entity.GroupSelection;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class GroupOrderView {
    private GroupOrderView() {}

    public record Summary(String id, Integer ownerId, String ownerName, String shopName,
                          String demand, String pickupPoint, BigDecimal pickupLat, BigDecimal pickupLng,
                          String status, int memberCount, Double distanceMeters,
                          LocalDateTime createdAt, LocalDateTime deadline) {}
    public record Member(Integer userId, String displayName, LocalDateTime joinedAt, String avatarUrl) {
        @org.apache.ibatis.annotations.AutomapConstructor
        public Member {}
        public Member(Integer userId, String displayName, LocalDateTime joinedAt) {
            this(userId,displayName,joinedAt,null);
        }
    }
    public record Detail(GroupOrder order, List<Member> members, List<GroupSelection> items) {}
}
