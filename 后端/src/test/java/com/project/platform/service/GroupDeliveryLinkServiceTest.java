package com.project.platform.service;

import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupDeliveryLinkMapper;
import com.project.platform.mapper.GroupOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupDeliveryLinkServiceTest {
    private GroupOrderMapper groups;
    private GroupDeliveryLinkMapper links;
    private GroupDeliveryLinkService service;
    private GroupOrder group;

    @BeforeEach
    void setup() {
        groups = mock(GroupOrderMapper.class);
        links = mock(GroupDeliveryLinkMapper.class);
        service = new GroupDeliveryLinkService(groups, links);
        group = new GroupOrder();
        group.setId("g1");
        group.setOwnerId(1);
        group.setStatus("ORDERED");
        when(groups.find("g1")).thenReturn(group);
        when(groups.lock("g1")).thenReturn(group);
        when(groups.isMember("g1", 1)).thenReturn(1);
        when(groups.isMember("g1", 2)).thenReturn(1);
    }

    @Test
    void membersCanReadAndOutsiderIsRejected() {
        when(links.find("g1")).thenReturn(new GroupDeliveryLinkMapper.Row("g1", "https://dpurl.cn/order123", LocalDateTime.now()));
        assertEquals("https://dpurl.cn/order123", service.get("g1", 1).shareUrl());
        assertEquals("https://dpurl.cn/order123", service.get("g1", 2).shareUrl());
        assertEquals("https://dpurl.cn/order123", service.get("g1", 2).shareText());
        assertThrows(IllegalArgumentException.class, () -> service.get("g1", 9));
    }

    @Test
    void onlyOwnerCanSaveExtractAndClearLinkInReadyOrOrderedState() {
        // 搭子与非成员禁止保存
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 2, "https://dpurl.cn/order123"));
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 9, "https://dpurl.cn/order123"));

        // OPEN 和 COMPLETED 阶段禁止修改
        group.setStatus("OPEN");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, "https://dpurl.cn/order123"));
        group.setStatus("COMPLETED");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, "https://dpurl.cn/order123"));

        // 支持从美团/淘宝闪购分享文案中自动提取 HTTPS 官方链接
        group.setStatus("ORDERED");
        when(links.find("g1")).thenReturn(new GroupDeliveryLinkMapper.Row("g1", "https://m.tb.cn/h.order456", LocalDateTime.now()));
        var saved = service.save("g1", 1, "快来看看外卖送到哪了 https://m.tb.cn/h.order456，马上送达！");
        assertEquals("https://m.tb.cn/h.order456", saved.shareUrl());
        verify(links).save("g1", "https://m.tb.cn/h.order456", "快来看看外卖送到哪了 https://m.tb.cn/h.order456，马上送达！");

        // 支持清空已分享链接
        when(links.find("g1")).thenReturn(new GroupDeliveryLinkMapper.Row("g1", "", LocalDateTime.now()));
        var cleared = service.save("g1", 1, "   ");
        assertEquals("", cleared.shareUrl());
        assertEquals("", cleared.shareText());
        assertNull(cleared.updatedAt());
        verify(links).save("g1", "", "");
    }

    @Test
    void rejectsNonOfficialOrCredentialLinks() {
        for (String bad : java.util.List.of(
            "http://waimai.meituan.com:81/order/1",
            "https://evil.example.com/meituan.com",
            "https://user:pass@waimai.meituan.com/order/1",
            "https://waimai.meituan.com:8443/order/1",
            "只有口令没有链接"
        )) {
            assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, bad));
        }
        verify(links, never()).save(anyString(), anyString(), anyString());
    }

    @Test void normalizesJdShareWhileKeepingOwnerAndStateRules() {
        when(links.find("g1")).thenReturn(new GroupDeliveryLinkMapper.Row("g1", "https://3.cn/order-test", null));
        service.save("g1", 1, "京东外卖 http://3.cn/order-test，查看订单");
        verify(links).save("g1", "https://3.cn/order-test", "京东外卖 http://3.cn/order-test，查看订单");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 2, "https://3.cn/order-test"));
        group.setStatus("COMPLETED");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, "https://3.cn/order-test"));
        verify(links, times(1)).save(anyString(), anyString(), anyString());
    }

    @Test void preservesPlatformTokenForMembersWithoutExposingItToOutsiders() {
        String original = "48₴TestToken£ https://m.tb.cn/h.test HU287 送你一份心意，订单已送达";
        var response = service.save("g1", 1, original);
        assertEquals("https://m.tb.cn/h.test", response.shareUrl());
        assertEquals(original, response.shareText());
        verify(links).save("g1", "https://m.tb.cn/h.test", original);
        when(links.find("g1")).thenReturn(new GroupDeliveryLinkMapper.Row("g1", "https://m.tb.cn/h.test", null, original));
        assertEquals(original, service.get("g1", 2).shareText());
        clearInvocations(links);
        assertThrows(IllegalArgumentException.class, () -> service.get("g1", 9));
        verifyNoInteractions(links);
    }

    @Test void cancelledOrderAndOversizedShareCannotOverwriteSavedLink() {
        group.setStatus("CANCELLED");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, "https://dpurl.cn/test"));
        group.setStatus("ORDERED");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, "x".repeat(6001) + " https://dpurl.cn/test"));
        verify(links, never()).save(anyString(), anyString(), anyString());
    }
}
