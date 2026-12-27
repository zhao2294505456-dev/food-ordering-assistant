package com.project.platform.controller;

import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.PhoneAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PhoneAuthControllerTest {
    private PhoneAuthService service;
    private UserMapper users;
    private PhoneAuthController controller;

    @BeforeEach
    void setup() {
        service = mock(PhoneAuthService.class);
        users = mock(UserMapper.class);
        controller = new PhoneAuthController(service, users);
    }

    @Test
    void rejectsNonUserRoleWhenAccessingMemberPhoneStatus() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("role", "ADMIN");
        request.setAttribute("adminId", 1);
        request.setAttribute("username", "admin");

        assertThrows(IllegalArgumentException.class, () -> controller.status(request));
        verifyNoInteractions(service);
    }

    @Test
    void rejectsDisabledUserWhenSendingBindingCode() {
        User disabled = new User();
        disabled.setId(5);
        disabled.setUsername("stu5");
        disabled.setStatus("禁用");
        when(users.selectById(5)).thenReturn(disabled);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("role", "USER");
        request.setAttribute("adminId", 5);
        request.setAttribute("username", "stu5");

        assertThrows(IllegalArgumentException.class,
                () -> controller.sendBinding(new PhoneAuthController.Send("13800000001", true), request));
        verifyNoInteractions(service);
    }

    @Test
    void allowsActiveUserToReadPhoneBindingStatus() {
        User active = new User();
        active.setId(7);
        active.setUsername("stu7");
        active.setStatus("正常");
        when(users.selectById(7)).thenReturn(active);
        when(service.status(7)).thenReturn(new PhoneAuthService.Status(true, "138****0001"));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("role", "USER");
        request.setAttribute("adminId", 7);
        request.setAttribute("username", "stu7");

        var result = controller.status(request);
        assertEquals("200", result.getCode());
        var status = (PhoneAuthService.Status) result.getData();
        assertTrue(status.verified());
        assertEquals("138****0001", status.maskedPhone());
    }
}
