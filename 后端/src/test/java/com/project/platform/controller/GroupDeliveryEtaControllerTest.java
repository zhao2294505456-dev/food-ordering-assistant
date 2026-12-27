package com.project.platform.controller;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupDeliveryEtaService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class GroupDeliveryEtaControllerTest {
    @Test void rolesDisabledAccountsAndIdentityMismatchCannotReadEvenWithSameNumericId() {
        var service=mock(GroupDeliveryEtaService.class);var users=mock(UserMapper.class);
        var controller=new GroupDeliveryEtaController(service,users);
        var request=new MockHttpServletRequest();var response=new MockHttpServletResponse();
        request.setAttribute("role","ADMIN");request.setAttribute("adminId",1);request.setAttribute("username","owner");
        assertThrows(IllegalArgumentException.class,()->controller.get("g",request,response));
        request.setAttribute("role","USER");var user=new User();user.setId(1);user.setUsername("owner");user.setStatus("禁用");when(users.selectById(1)).thenReturn(user);
        assertThrows(IllegalArgumentException.class,()->controller.get("g",request,response));
        user.setStatus("启用");request.setAttribute("username","another");
        assertThrows(IllegalArgumentException.class,()->controller.get("g",request,response));
        verifyNoInteractions(service);assertEquals("no-store",response.getHeader("Cache-Control"));
    }
    @Test void malformedDateResponseAlsoDisablesCaching() {
        var controller=new GroupDeliveryEtaController(mock(GroupDeliveryEtaService.class),mock(UserMapper.class));
        var response=new MockHttpServletResponse();
        assertEquals("422",controller.malformed(response).getCode());assertEquals("no-store",response.getHeader("Cache-Control"));
    }
}
