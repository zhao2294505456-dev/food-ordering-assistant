package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.dto.AssistantRequest;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.AssistantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/member/group-orders")
public class AssistantController {
    private final AssistantService service;
    private final UserMapper users;
    public AssistantController(AssistantService service, UserMapper users) { this.service = service; this.users = users; }

    @PostMapping("/assistant/chat")
    public Result chat(@RequestBody AssistantRequest.Chat body, HttpServletRequest request) {
        return Result.success(service.chat(userId(request), body));
    }
    @GetMapping("/{id}/assistant-offer")
    public Result offer(@PathVariable String id, HttpServletRequest request) {
        return Result.success(service.offer(id, userId(request)));
    }
    @PutMapping("/{id}/assistant-offer")
    public Result save(@PathVariable String id, @RequestBody AssistantRequest.Offer body, HttpServletRequest request) {
        return Result.success(service.saveOffer(id, userId(request), body));
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) { return Result.error("422", error.getMessage()); }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public Result malformed() { return Result.error("422", "助手请求格式有误，请检查金额和输入内容"); }

    private Integer userId(HttpServletRequest request) {
        if (!"USER".equals(request.getAttribute("role"))) throw new IllegalArgumentException("请使用用户账号进入拼单");
        Object rawId = request.getAttribute("adminId");
        Integer id = rawId instanceof Integer value ? value : null;
        var user = id == null ? null : users.selectById(id);
        if (user == null || !user.getUsername().equals(request.getAttribute("username")) || "禁用".equals(user.getStatus())) {
            throw new IllegalArgumentException("请使用有效的用户账号登录");
        }
        return id;
    }
}
