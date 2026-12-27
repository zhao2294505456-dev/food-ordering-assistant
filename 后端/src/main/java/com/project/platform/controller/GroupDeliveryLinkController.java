package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupDeliveryLinkService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/member/group-orders/{id}/delivery-link")
public class GroupDeliveryLinkController {
    private final GroupDeliveryLinkService service;
    private final UserMapper users;

    public record SaveRequest(String shareUrl) {}

    public GroupDeliveryLinkController(GroupDeliveryLinkService service, UserMapper users) {
        this.service = service;
        this.users = users;
    }

    @GetMapping
    public Result get(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(service.get(id, userId(request)));
    }

    @PutMapping
    public Result save(@PathVariable String id, @RequestBody(required = false) SaveRequest body,
                       HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        String url = body == null ? "" : body.shareUrl();
        return Result.success(service.save(id, userId(request), url));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) { return Result.error("422", error.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result malformed() { return Result.error("422", "进度链接请求格式有误"); }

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
