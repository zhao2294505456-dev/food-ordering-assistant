package com.project.platform.service;

import com.project.platform.dto.GroupOrderRequest;
import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.mapper.GroupSelectionMapper;
import com.project.platform.vo.GroupOrderView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class GroupOrderService {
    private final GroupOrderMapper mapper;
    private final GroupSelectionMapper items;
    private final GroupManagementService management;

    private final GroupNotificationService notifications;
    public GroupOrderService(GroupOrderMapper mapper, GroupSelectionMapper items, GroupManagementService management, GroupNotificationService notifications) { this.mapper = mapper; this.items = items; this.management = management; this.notifications=notifications; }

    public List<GroupOrderView.Summary> list(Integer userId, boolean mine, BigDecimal lat, BigDecimal lng,
                                             Double radiusMeters, Integer page, Integer size) {
        boolean hasLocation = lat != null || lng != null;
        if (hasLocation && !GeoDistance.isValid(lat, lng)) {
            throw new IllegalArgumentException("定位坐标无效，请重新选择位置后再查看附近拼单");
        }
        Double radius = null;
        if (radiusMeters != null) {
            if (radiusMeters < 0 || radiusMeters > 50000) throw new IllegalArgumentException("附近范围无效，可选择 500 米、1 公里或 2 公里");
            radius = radiusMeters;
        }
        int pageSize = size == null ? 100 : Math.min(Math.max(size, 1), 100);
        int pageNo = page == null ? 1 : Math.max(page, 1);
        int offset = (pageNo - 1) * pageSize;
        return mapper.list(userId, mine, lat, lng, radius, offset, pageSize);
    }

    @Transactional
    public GroupOrderView.Detail create(Integer userId, GroupOrderRequest.Create request) {
        GroupOrder group = new GroupOrder();
        group.setId(UUID.randomUUID().toString());
        group.setOwnerId(userId);
        group.setShopName(required(request.shopName(), 80, "店名"));
        group.setDemand(required(request.demand(), 1000, "拼单需求"));
        group.setPickupPoint(required(request.pickupPoint(), 120, "取餐地点"));
        BigDecimal lat = request.pickupLat();
        BigDecimal lng = request.pickupLng();
        if ((lat == null) != (lng == null)) throw new IllegalArgumentException("取餐点经纬度需同时填写，或都不填使用手动地址");
        if (lat != null && !GeoDistance.isValid(lat, lng)) throw new IllegalArgumentException("取餐点坐标超出有效范围，请重新选点");
        group.setPickupLat(lat == null ? null : lat.setScale(6, BigDecimal.ROUND_HALF_UP));
        group.setPickupLng(lng == null ? null : lng.setScale(6, BigDecimal.ROUND_HALF_UP));
        group.setMeituanUrl(CheckoutLinkValidator.normalize(request.meituanUrl() == null ? "" : request.meituanUrl(), "meituan"));
        group.setTaobaoUrl(CheckoutLinkValidator.normalize(request.taobaoUrl() == null ? "" : request.taobaoUrl(), "taobao"));
        if (request.deadline() != null && !request.deadline().isAfter(CampusClock.now())) throw new IllegalArgumentException("截止时间需晚于当前时间");
        group.setDeadline(request.deadline());
        mapper.insert(group);
        mapper.insertPlan(group);
        management.initialize(group.getId());
        mapper.join(group.getId(), userId);
        management.memberJoined(group.getId(), userId);
        return detail(group.getId(), userId);
    }

    public GroupOrderView.Detail detail(String id, Integer userId) {
        GroupOrder group = mapper.find(id);
        if (group == null || mapper.isMember(id, userId) == 0) throw new IllegalArgumentException("拼单不存在或无权访问");
        return new GroupOrderView.Detail(group, mapper.members(id), items.list(id));
    }

    @Transactional
    public GroupOrderView.Detail join(String id, Integer userId) {
        GroupOrder group = mapper.lock(id);
        if (group == null) throw new IllegalArgumentException("拼单不存在或无权访问");
        boolean member = mapper.isMember(id, userId) > 0;
        if ("CANCELLED".equals(group.getStatus()) && member) throw new IllegalArgumentException("拼单已取消，不能继续加入");
        if (member) return detail(id, userId);
        if (!"OPEN".equals(group.getStatus()) || management.paused(id) || (group.getDeadline() != null && !group.getDeadline().isAfter(CampusClock.now())))
            throw new IllegalArgumentException("拼单不存在或无权访问");
        if (mapper.blockBetween(userId, group.getOwnerId()) > 0) throw new IllegalArgumentException("你们已互相拉黑，不能加入该拼单");
        mapper.join(id, userId);
        management.memberJoined(id, userId);
        notifications.joined(group, userId);
        return detail(id, userId);
    }

    @Transactional
    public GroupOrderView.Detail ready(String id, Integer userId) {
        GroupOrder group = ownerLocked(id, userId);
        if ("READY".equals(group.getStatus())) return detail(id, userId);
        if (!"OPEN".equals(group.getStatus())) throw new IllegalArgumentException("当前状态不能确认清单");
        if (mapper.members(id).size() < 2) throw new IllegalArgumentException("再有一位搭子加入即可确认拼单");
        management.requireConfirmed(id);
        group.setStatus("READY");
        mapper.update(group);
        management.bump(id);
        return detail(id, userId);
    }

    @Transactional
    public GroupOrderView.Detail checkout(String id, Integer userId, GroupOrderRequest.Checkout request) {
        GroupOrder group = ownerLocked(id, userId);
        if ("ORDERED".equals(group.getStatus())) throw new IllegalArgumentException("存在下单记录，不能修改下单草稿");
        if (!List.of("OPEN", "READY").contains(group.getStatus())) throw new IllegalArgumentException("当前拼单已结束，不能修改下单草稿");
        management.requireVersion(id, request.expectedVersion());
        String meituanUrl = CheckoutLinkValidator.normalize(request.meituanUrl(), "meituan");
        String taobaoUrl = CheckoutLinkValidator.normalize(request.taobaoUrl(), "taobao");
        management.checkoutChanged(id, group, userId, meituanUrl, taobaoUrl);
        group.setMeituanUrl(meituanUrl);
        group.setTaobaoUrl(taobaoUrl);
        group.setDraftActualAmount(amount(request.draftActualAmount(), false));
        group.setDraftOrderTail(optional(request.draftOrderTail(), 32, "订单尾号"));
        mapper.update(group);
        management.bump(id);
        return detail(id, userId);
    }

    @Transactional
    public GroupOrderView.Detail ordered(String id, Integer userId, GroupOrderRequest.Ordered request) {
        GroupOrder group = ownerLocked(id, userId);
        if (!"READY".equals(group.getStatus())) throw new IllegalArgumentException("请先确认清单，再记录已下单");
        if (!List.of("meituan", "taobao").contains(request.platform() == null ? "" : request.platform())) {
            throw new IllegalArgumentException("请选择实际下单的平台");
        }
        group.setActualAmount(amount(request.actualAmount(), true));
        group.setOrderTail(optional(request.orderTail(), 32, "订单尾号"));
        group.setOrderedPlatform(request.platform());
        group.setStatus("ORDERED");
        mapper.update(group);
        management.bump(id);
        notifications.ordered(group, userId);
        return detail(id, userId);
    }

    private GroupOrder ownerLocked(String id, Integer userId) {
        GroupOrder group = requireGroup(mapper.lock(id));
        if (!group.getOwnerId().equals(userId)) throw new IllegalArgumentException("仅发起人（代下单人）可以操作");
        return group;
    }

    private void requireMember(String id, Integer userId) {
        if (mapper.isMember(id, userId) == 0) throw new IllegalArgumentException("请先加入该拼单再查看详情");
    }

    private GroupOrder requireGroup(GroupOrder group) {
        if (group == null) throw new IllegalArgumentException("拼单不存在");
        return group;
    }

    private String required(String value, int max, String label) {
        String result = optional(value, max, label);
        if (result.isEmpty()) throw new IllegalArgumentException("请填写" + label);
        return result;
    }

    private String optional(String value, int max, String label) {
        String result = value == null ? "" : value.trim();
        if (result.length() > max) throw new IllegalArgumentException(label + "过长");
        return result;
    }

    private BigDecimal amount(BigDecimal value, boolean required) {
        if (value == null && !required) return null;
        if (value == null || value.signum() <= 0 || value.compareTo(new BigDecimal("9999.99")) > 0
                || value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("实付金额应为0.01至9999.99元，最多两位小数");
        }
        return value;
    }
}
