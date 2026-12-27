package com.project.platform.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class GroupOrderRequest {
    private GroupOrderRequest() {}

    public record Create(String shopName, String demand, String pickupPoint, String meituanUrl,
                         String taobaoUrl, @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime deadline,
                         BigDecimal pickupLat, BigDecimal pickupLng) {
        public Create(String shopName, String demand, String pickupPoint) { this(shopName, demand, pickupPoint, "", "", null, null, null); }
    }
    public record Checkout(String meituanUrl, String taobaoUrl,
                           BigDecimal draftActualAmount, String draftOrderTail, Long expectedVersion) {
        public Checkout(String meituanUrl, String taobaoUrl, BigDecimal draftActualAmount, String draftOrderTail) {
            this(meituanUrl, taobaoUrl, draftActualAmount, draftOrderTail, null);
        }
    }
    public record Ordered(String platform, BigDecimal actualAmount, String orderTail) {}
}
