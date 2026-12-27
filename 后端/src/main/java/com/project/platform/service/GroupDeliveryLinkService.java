package com.project.platform.service;

import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupDeliveryLinkMapper;
import com.project.platform.mapper.GroupOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/** 外部外卖订单/配送进度分享链接：仅本单成员可读，仅发起人在锁单后至结束前可维护。 */
@Service
public class GroupDeliveryLinkService {
    private final GroupOrderMapper groups;
    private final GroupDeliveryLinkMapper links;

    public GroupDeliveryLinkService(GroupOrderMapper groups, GroupDeliveryLinkMapper links) {
        this.groups = groups;
        this.links = links;
    }

    public record View(String shareUrl, LocalDateTime updatedAt, String shareText) {
        public View(String shareUrl, LocalDateTime updatedAt) { this(shareUrl, updatedAt, shareUrl); }
    }

    public View get(String id, Integer userId) {
        GroupOrder group = groups.find(id);
        if (group == null || groups.isMember(id, userId) == 0) {
            throw new IllegalArgumentException("仅本单成员可以查看外卖订单进度链接");
        }
        var row = links.find(id);
        if (row == null || row.shareUrl() == null || row.shareUrl().isBlank()) {
            return new View("", null);
        }
        return new View(row.shareUrl(), row.updatedAt(), row.shareText() == null || row.shareText().isBlank() ? row.shareUrl() : row.shareText());
    }

    @Transactional
    public View save(String id, Integer userId, String rawUrl) {
        GroupOrder group = groups.lock(id);
        if (group == null || groups.isMember(id, userId) == 0) {
            throw new IllegalArgumentException("仅本单成员可以操作该拼单");
        }
        if (!group.getOwnerId().equals(userId)) {
            throw new IllegalArgumentException("仅发起人可以设置外卖订单进度链接");
        }
        if (!List.of("READY", "ORDERED").contains(group.getStatus())) {
            throw new IllegalArgumentException("OPEN".equals(group.getStatus())
                ? "请先确认拼单清单后再分享外卖订单进度链接"
                : "拼单已结束，不能再修改外卖订单进度链接");
        }
        String normalized = CheckoutLinkValidator.normalizeOrderShareLink(rawUrl);
        String shareText = normalized.isEmpty() ? "" : rawUrl.trim();
        links.save(id, normalized, shareText);
        var saved = links.find(id);
        return normalized.isEmpty() ? new View("", null) : new View(normalized, saved == null ? null : saved.updatedAt(), shareText);
    }
}
