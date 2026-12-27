package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupNotificationService;
import com.project.platform.service.DingdingChatService;
import com.project.platform.dto.DingdingRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/member/group-notifications")
public class GroupNotificationController {
    private final GroupNotificationService service;
    private final UserMapper users;
    private final DingdingChatService chat;
    public GroupNotificationController(GroupNotificationService service,UserMapper users,DingdingChatService chat) { this.service=service; this.users=users; this.chat=chat; }
    public record ReadAll(Long throughId) {}
    @PostMapping("/chat") public Result chat(@RequestBody DingdingRequest.Chat body,HttpServletRequest request) { return Result.success(chat.chat(actor(request),body)); }
    @GetMapping public Result list(@RequestParam(required=false) Long beforeId,@RequestParam(required=false) Integer limit,HttpServletRequest request) {
        return Result.success(service.list(actor(request),beforeId,limit));
    }
    @GetMapping("/summary") public Result summary(HttpServletRequest request) { return Result.success(service.summary(actor(request))); }
    @PostMapping("/{id}/read") public Result read(@PathVariable Long id,HttpServletRequest request) { service.read(actor(request),id); return Result.success(); }
    @PostMapping("/read-all") public Result readAll(@RequestBody ReadAll body,HttpServletRequest request) { service.readAll(actor(request),body.throughId()); return Result.success(); }
    @ExceptionHandler(IllegalArgumentException.class) public Result invalid(IllegalArgumentException error) { return Result.error("422",error.getMessage()); }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class) public Result malformed() { return Result.error("422","盯盯请求格式有误，请检查问题和对话内容"); }
    private Integer actor(HttpServletRequest request) {
        if(!"USER".equals(request.getAttribute("role")) || !(request.getAttribute("adminId") instanceof Integer id)) throw new IllegalArgumentException("请使用用户账号查看拼单提醒");
        var user=users.selectById(id);
        if(user==null || "禁用".equals(user.getStatus()) || !user.getUsername().equals(request.getAttribute("username"))) throw new IllegalArgumentException("请使用有效的用户账号登录");
        return id;
    }
}
