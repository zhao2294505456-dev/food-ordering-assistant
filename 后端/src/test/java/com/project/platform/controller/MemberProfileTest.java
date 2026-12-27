package com.project.platform.controller;

import com.project.platform.entity.User;
import com.project.platform.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MemberProfileTest {
    private final UserService users = mock(UserService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        User member = new User();
        member.setId(7);
        member.setUsername("member7");
        member.setPassword("demo-only");
        member.setStatus("启用");
        when(users.selectById(7)).thenReturn(member);
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userService", users);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private MockHttpServletRequestBuilder member(MockHttpServletRequestBuilder req) {
        return req.requestAttr("adminId", 7).requestAttr("username", "member7").requestAttr("role", "USER");
    }

    @Test void profileContainsOnlyPublicProfileFields() throws Exception {
        mvc.perform(member(get("/user/info"))).andExpect(jsonPath("$.data.username").value("member7"))
            .andExpect(jsonPath("$.data.password").doesNotExist()).andExpect(jsonPath("$.data.status").doesNotExist());
    }

    @Test void editingNeverWritesAccountManagementFields() throws Exception {
        mvc.perform(member(put("/user/AppUpdate")).contentType("application/json")
            .content("{\"nickname\":\"New name\",\"status\":\"disabled\",\"password\":\"demo\",\"id\":99}"))
            .andExpect(jsonPath("$.code").value("200"));
        var captor = ArgumentCaptor.forClass(User.class);
        verify(users).updateById(captor.capture());
        User changes = captor.getValue();
        assertEquals(Integer.valueOf(7), changes.getId());
        assertEquals("New name", changes.getNickname());
        assertNull(changes.getPassword());
        assertNull(changes.getStatus());
    }

    @Test void anotherRoleCannotReadMemberProfile() throws Exception {
        mvc.perform(get("/user/info").requestAttr("adminId", 7).requestAttr("role", "ADMIN"))
            .andExpect(jsonPath("$.code").value("403"));
    }
}
