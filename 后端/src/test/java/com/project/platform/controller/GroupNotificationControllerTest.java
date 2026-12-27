package com.project.platform.controller;

import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupNotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupNotificationControllerTest {
    @Test void chatRejectsAdminAndUsesOnlyAuthenticatedUser() {
        var chat=mock(com.project.platform.service.DingdingChatService.class);
        var users=mock(UserMapper.class);
        var controller=new GroupNotificationController(mock(GroupNotificationService.class),users,chat);
        var request=new MockHttpServletRequest(); request.setAttribute("role","ADMIN"); request.setAttribute("adminId",7);
        var body=new com.project.platform.dto.DingdingRequest.Chat("谁找我拼单",null,java.util.List.of());
        assertThrows(IllegalArgumentException.class,()->controller.chat(body,request)); verifyNoInteractions(chat);
        request.setAttribute("role","USER"); request.setAttribute("username","student"); request.addParameter("userId","99");
        User user=new User(); user.setId(7); user.setUsername("student"); when(users.selectById(7)).thenReturn(user);
        controller.chat(body,request); verify(chat).chat(7,body); verify(chat,never()).chat(eq(99),any());
    }
    @Test void rejectsAdminDisabledAndMismatchedIdentityBeforeReadingMessages() {
        var service=mock(GroupNotificationService.class); var users=mock(UserMapper.class);
        var controller=new GroupNotificationController(service,users,mock(com.project.platform.service.DingdingChatService.class));
        var request=new MockHttpServletRequest(); request.setAttribute("role","ADMIN"); request.setAttribute("adminId",1);
        assertThrows(IllegalArgumentException.class,()->controller.summary(request));
        request.setAttribute("role","USER"); request.setAttribute("username","other");
        User user=new User(); user.setId(1); user.setUsername("owner"); when(users.selectById(1)).thenReturn(user);
        assertThrows(IllegalArgumentException.class,()->controller.summary(request));
        request.setAttribute("username","owner"); user.setStatus("禁用");
        assertThrows(IllegalArgumentException.class,()->controller.read(1L,request)); verifyNoInteractions(service);
    }
    @Test void usesOnlyTheTokenActorAndPreservesReadAllSnapshotBoundary() {
        var service=mock(GroupNotificationService.class); var users=mock(UserMapper.class);
        var controller=new GroupNotificationController(service,users,mock(com.project.platform.service.DingdingChatService.class));
        User user=new User(); user.setId(7); user.setUsername("student"); when(users.selectById(7)).thenReturn(user);
        var request=new MockHttpServletRequest(); request.setAttribute("role","USER"); request.setAttribute("adminId",7); request.setAttribute("username","student");
        request.addParameter("userId","99");
        controller.readAll(new GroupNotificationController.ReadAll(41L),request);
        verify(service).readAll(7,41L); verify(service,never()).readAll(eq(99),any());
    }
}
