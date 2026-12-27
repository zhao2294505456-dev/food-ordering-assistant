package com.project.platform.service;

import com.project.platform.dto.GroupOrderRequest;
import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.vo.GroupOrderView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupOrderServiceTest {
    private GroupOrderMapper mapper;
    private GroupOrderService service;
    private GroupOrder group;
    private GroupNotificationService notifications;

    @BeforeEach void setup() {
        mapper = mock(GroupOrderMapper.class);
        notifications = mock(GroupNotificationService.class);
        service = new GroupOrderService(mapper, mock(com.project.platform.mapper.GroupSelectionMapper.class), mock(GroupManagementService.class), notifications);
        group = new GroupOrder(); group.setId("group-1"); group.setOwnerId(1); group.setStatus("OPEN");
        when(mapper.lock("group-1")).thenReturn(group);
        when(mapper.find("group-1")).thenReturn(group);
        when(mapper.isMember("group-1", 1)).thenReturn(1);
        when(mapper.members("group-1")).thenReturn(List.of(
                new GroupOrderView.Member(1, "A", null), new GroupOrderView.Member(2, "B", null)));
    }

    @Test void onlyOwnerCanSaveOrConfirm() {
        assertThrows(IllegalArgumentException.class, () -> service.ready("group-1", 2));
        assertThrows(IllegalArgumentException.class, () -> service.checkout("group-1", 2,
                new GroupOrderRequest.Checkout("", "", null, "")));
        verify(mapper, never()).update(any());
    }

    @Test void outsidersCannotReadOrderDetails() {
        assertThrows(IllegalArgumentException.class, () -> service.detail("group-1", 3));
    }

    @Test void missingAndUnauthorizedDetailsHaveSameMessage() {
        var unauthorized = assertThrows(IllegalArgumentException.class, () -> service.detail("group-1", 3));
        var missing = assertThrows(IllegalArgumentException.class, () -> service.detail("missing", 3));
        assertEquals(unauthorized.getMessage(), missing.getMessage());
    }

    @Test void cancelledGroupRejectsExistingMemberJoin() {
        group.setStatus("CANCELLED");
        assertThrows(IllegalArgumentException.class, () -> service.join("group-1", 1));
        verify(mapper, never()).join(anyString(), anyInt());
    }

    @Test void outsiderCannotDistinguishMissingFromClosedJoin() {
        var missing = assertThrows(IllegalArgumentException.class, () -> service.join("missing", 3));
        group.setStatus("CANCELLED");
        var cancelled = assertThrows(IllegalArgumentException.class, () -> service.join("group-1", 3));
        group.setStatus("READY");
        var ready = assertThrows(IllegalArgumentException.class, () -> service.join("group-1", 3));
        assertEquals(missing.getMessage(), cancelled.getMessage());
        assertEquals(missing.getMessage(), ready.getMessage());
    }

    @Test void savingLinksAndDraftDoesNotMarkOrdered() {
        service.checkout("group-1", 1, new GroupOrderRequest.Checkout(
                "店铺 https://dpurl.cn/123", "", new BigDecimal("35.20"), "8821"));
        assertEquals("OPEN", group.getStatus());
        assertEquals("https://dpurl.cn/123", group.getMeituanUrl());
        assertEquals(new BigDecimal("35.20"), group.getDraftActualAmount());
        assertNull(group.getActualAmount());
    }

    @Test void needsTwoMembersBeforeLocking() {
        when(mapper.members("group-1")).thenReturn(List.of(new GroupOrderView.Member(1, "A", null)));
        assertThrows(IllegalArgumentException.class, () -> service.ready("group-1", 1));
        assertEquals("OPEN", group.getStatus());
    }

    @Test void onePartnerIsEnoughToConfirmAndRecordTheOrder() {
        // setup中的成员只有发起人和一位搭子，不需要等待其他人。
        service.ready("group-1", 1);
        assertEquals("READY", group.getStatus());
        service.ordered("group-1", 1,
                new GroupOrderRequest.Ordered("taobao", new BigDecimal("24.00"), "1201"));
        assertEquals("ORDERED", group.getStatus());
        verify(notifications, times(1)).ordered(group, 1);
        assertEquals(new BigDecimal("24.00"), group.getActualAmount());
    }

    @Test void moreThanSixPeopleCanJoinBeforeTheOwnerConfirms() {
        List<GroupOrderView.Member> members = new ArrayList<>();
        for (int userId = 1; userId <= 6; userId++) {
            members.add(new GroupOrderView.Member(userId, "同学" + userId, null));
        }
        when(mapper.members("group-1")).thenAnswer(invocation -> List.copyOf(members));
        doAnswer(invocation -> {
            members.add(new GroupOrderView.Member(7, "同学7", null));
            return null;
        }).when(mapper).join("group-1", 7);
        when(mapper.isMember("group-1", 7)).thenAnswer(invocation -> members.size() > 6 ? 1 : 0);
        assertEquals(7, service.join("group-1", 7).members().size());
        service.join("group-1", 7);
        verify(notifications, times(1)).joined(group, 7);
        service.ready("group-1", 1);
        assertEquals("READY", group.getStatus());
    }

    @Test void lockedGroupRejectsNewMembers() {
        group.setStatus("READY");
        assertThrows(IllegalArgumentException.class, () -> service.join("group-1", 3));
        verify(mapper, never()).join(anyString(), anyInt());
    }

    @Test void existingMemberCanReenterWithoutDuplicateJoin() {
        group.setStatus("READY");
        assertEquals(group, service.join("group-1", 1).order());
        verify(mapper, never()).join(anyString(), anyInt());
        verifyNoInteractions(notifications);
    }

    @Test void expiredGroupRejectsNewMembersButAllowsExistingMembersAndOwnerToConfirm() {
        group.setDeadline(java.time.LocalDateTime.now().minusMinutes(1));
        assertThrows(IllegalArgumentException.class, () -> service.join("group-1", 3));
        assertEquals(group, service.join("group-1", 1).order());
        service.ready("group-1", 1); assertEquals("READY", group.getStatus());
    }

    @Test void explicitConfirmationRequiredForOrderedState() {
        assertThrows(IllegalArgumentException.class, () -> service.ordered("group-1", 1,
                new GroupOrderRequest.Ordered("meituan", new BigDecimal("30"), "")));
        service.ready("group-1", 1);
        service.ordered("group-1", 1, new GroupOrderRequest.Ordered("meituan", new BigDecimal("30.50"), "8821"));
        assertEquals("ORDERED", group.getStatus());
        assertEquals(new BigDecimal("30.50"), group.getActualAmount());
        assertThrows(IllegalArgumentException.class, () -> service.checkout("group-1", 1,
                new GroupOrderRequest.Checkout("", "", null, "")));
    }

    @Test void rejectsNegativeAndOverPreciseAmounts() {
        group.setStatus("READY");
        for (String value : List.of("0", "-1", "10000", "1.001")) {
            assertThrows(IllegalArgumentException.class, () -> service.ordered("group-1", 1,
                    new GroupOrderRequest.Ordered("taobao", new BigDecimal(value), "")));
        }
        verify(mapper, never()).update(any());
    }

    @Test void rejectsUnmatchedPickupCoordinates() {
        assertThrows(IllegalArgumentException.class, () -> service.create(1,
                new GroupOrderRequest.Create("店名", "需求", "东门", "", "", null,
                        BigDecimal.valueOf(39.9), null)));
        assertThrows(IllegalArgumentException.class, () -> service.create(1,
                new GroupOrderRequest.Create("店名", "需求", "东门", "", "", null,
                        null, BigDecimal.valueOf(116.39))));
        verify(mapper, never()).insert(any());
    }

    @Test void rejectsOutOfRangePickupCoordinates() {
        assertThrows(IllegalArgumentException.class, () -> service.create(1,
                new GroupOrderRequest.Create("店名", "需求", "东门", "", "", null,
                        BigDecimal.valueOf(999), BigDecimal.valueOf(116.39))));
        verify(mapper, never()).insert(any());
    }

    @Test void createKeepsValidPickupCoordinates() {
        // create 末尾会回查详情；mock 需要覆盖随机生成的拼单 id。
        when(mapper.find(anyString())).thenReturn(group);
        when(mapper.isMember(anyString(), anyInt())).thenReturn(1);
        service.create(1, new GroupOrderRequest.Create("店名", "需求", "东门取餐点", "", "", null,
                BigDecimal.valueOf(39.9075), BigDecimal.valueOf(116.3972)));
        org.mockito.ArgumentCaptor<GroupOrder> captor = org.mockito.ArgumentCaptor.forClass(GroupOrder.class);
        verify(mapper).insert(captor.capture());
        GroupOrder saved = captor.getValue();
        assertEquals(BigDecimal.valueOf(39.907500).setScale(6), saved.getPickupLat());
        assertEquals(BigDecimal.valueOf(116.397200).setScale(6), saved.getPickupLng());
    }
}
