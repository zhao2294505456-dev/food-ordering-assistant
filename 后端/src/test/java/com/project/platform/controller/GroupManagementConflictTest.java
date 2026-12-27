package com.project.platform.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupManagementService;
import com.project.platform.service.GroupOrderService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupManagementConflictTest {
    private GroupManagementService management;
    private GroupOrderController controller;
    private HttpServletRequest request;
    private final GroupManagementService.Action body = new GroupManagementService.Action(1L, null, null, null);

    @BeforeEach void setup() {
        management = mock(GroupManagementService.class);
        UserMapper users = mock(UserMapper.class);
        request = mock(HttpServletRequest.class);
        User user = new User(); user.setId(1); user.setUsername("synthetic"); user.setStatus("正常");
        when(users.selectById(1)).thenReturn(user);
        when(request.getAttribute("adminId")).thenReturn(1);
        when(request.getAttribute("username")).thenReturn("synthetic");
        controller = new GroupOrderController(mock(GroupOrderService.class), users, management, new ObjectMapper());
    }

    @Test void knownLockConflictGetsRetryableBusinessCodeWithoutDatabaseDetails() {
        when(management.action("group",1,"key","pause",body)).thenThrow(new CannotAcquireLockException("database detail"));
        var response = controller.action("group","pause","key",body,request);
        assertEquals("422",response.getCode());
        assertEquals("CONCURRENT_RETRY",((Map<?,?>)response.getData()).get("reasonCode"));
        assertTrue(response.getMsg().contains("并发冲突"));
        assertFalse(response.getMsg().contains("database detail"));
    }

    @Test void unknownServerFailureIsNotMisclassifiedAsRetryableLockConflict() {
        when(management.action("group",1,"key","pause",body)).thenThrow(new IllegalStateException("unexpected"));
        assertThrows(IllegalStateException.class, () -> controller.action("group","pause","key",body,request));
    }
}
