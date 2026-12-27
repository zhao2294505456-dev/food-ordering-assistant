package com.project.platform.controller;

import com.project.platform.config.JwtUtil;
import com.project.platform.config.LoginInterceptor;
import com.project.platform.entity.User;
import com.project.platform.exception.CustomException;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.AssistantService;
import com.project.platform.vo.AssistantView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AssistantControllerTest {
    @TempDir Path folder;
    private AssistantService service;
    private UserMapper users;
    private MockMvc mvc;
    private JwtUtil jwt;
    private LoginInterceptor interceptor;

    @BeforeEach
    void setup() throws Exception {
        service = mock(AssistantService.class);
        users = mock(UserMapper.class);
        mvc = MockMvcBuilders.standaloneSetup(new AssistantController(service, users)).build();
        jwt = new JwtUtil("", folder.resolve("jwt.key").toString());
        interceptor = new LoginInterceptor();
        ReflectionTestUtils.setField(interceptor, "jwtUtil", jwt);

        User active = new User();
        active.setId(7);
        active.setUsername("student_a");
        active.setStatus("启用");
        when(users.selectById(7)).thenReturn(active);
    }

    @Test
    void ignoresSpoofedUserIdInBodyAndUsesAuthenticatedUser() throws Exception {
        when(service.chat(eq(7), any())).thenReturn(
            new AssistantView.Reply("你好", "BASIC", "", "", "", null, List.of()));
        mvc.perform(post("/member/group-orders/assistant/chat")
                .requestAttr("role", "USER")
                .requestAttr("adminId", 7)
                .requestAttr("username", "student_a")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":999,\"ownerId\":999,\"message\":\"你好\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("200"))
            .andExpect(jsonPath("$.data.text").value("你好"));
        verify(service).chat(eq(7), any());
    }

    @Test
    void rejectsAdminAndRiderRolesInBothInterceptorAndController() throws Exception {
        String adminToken = jwt.generateToken(1, "admin", "ADMIN");
        String riderToken = jwt.generateToken(2, "rider", "RIDER");
        for (String path : List.of("/member/group-orders/assistant/chat", "/member/group-orders/g1/assistant-offer")) {
            for (String token : List.of(adminToken, riderToken)) {
                MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
                req.addHeader("token", token);
                assertThrows(CustomException.class, () -> interceptor.preHandle(req, new MockHttpServletResponse(), new Object()));
            }
        }

        mvc.perform(get("/member/group-orders/g1/assistant-offer")
                .requestAttr("role", "ADMIN")
                .requestAttr("adminId", 7)
                .requestAttr("username", "student_a"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("422"));

        mvc.perform(put("/member/group-orders/g1/assistant-offer")
                .requestAttr("role", "RIDER")
                .requestAttr("adminId", 7)
                .requestAttr("username", "student_a")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10,\"enabled\":true,\"version\":0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("422"));
        verifyNoInteractions(service);
    }

    @Test
    void rejectsDisabledUserAndMalformedJsonWith422() throws Exception {
        User disabled = new User();
        disabled.setId(8);
        disabled.setUsername("student_disabled");
        disabled.setStatus("禁用");
        when(users.selectById(8)).thenReturn(disabled);

        mvc.perform(post("/member/group-orders/assistant/chat")
                .requestAttr("role", "USER")
                .requestAttr("adminId", 8)
                .requestAttr("username", "student_disabled")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"你好\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("422"));

        mvc.perform(put("/member/group-orders/g1/assistant-offer")
                .requestAttr("role", "USER")
                .requestAttr("adminId", 7)
                .requestAttr("username", "student_a")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":\"not-a-number\",\"enabled\":true,\"version\":0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("422"));
        verifyNoInteractions(service);
    }
}
