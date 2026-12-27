package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.dto.MessageRequest;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.MessageService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/member/messages")
public class MessageController {
    private final MessageService service;
    private final UserMapper users;

    public MessageController(MessageService service, UserMapper users) {
        this.service = service;
        this.users = users;
    }

    @GetMapping("/conversations")
    public Result conversations(HttpServletRequest request) {
        return Result.success(service.conversations(userId(request)));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public Result messages(@PathVariable String conversationId,
                           @RequestParam(required = false) Long beforeId,
                           @RequestParam(required = false) Long afterId,
                           HttpServletRequest request) {
        Integer userId = userId(request);
        if (afterId != null) return Result.success(service.poll(conversationId, userId, afterId));
        return Result.success(service.history(conversationId, userId, beforeId));
    }

    @PostMapping("/conversations")
    public Result create(@RequestBody MessageRequest.CreateConversation body, HttpServletRequest request) {
        return Result.success(service.create(userId(request), body));
    }

    @PostMapping("/conversations/{conversationId}/messages")
    public Result send(@PathVariable String conversationId, @RequestBody MessageRequest.SendMessage body,
                       HttpServletRequest request) {
        return Result.success(service.send(conversationId, userId(request), body));
    }

    @PostMapping("/conversations/{conversationId}/suggest")
    public Result suggest(@PathVariable String conversationId, HttpServletRequest request) {
        return Result.success(service.suggest(conversationId, userId(request)));
    }

    @PostMapping("/messages/{messageId}/recall")
    public Result recall(@PathVariable Long messageId, HttpServletRequest request) {
        service.recall(messageId, userId(request));
        return Result.success();
    }

    @PostMapping("/conversations/{conversationId}/read")
    public Result read(@PathVariable String conversationId, HttpServletRequest request) {
        service.read(conversationId, userId(request));
        return Result.success();
    }

    @GetMapping("/unread-count")
    public Result unreadCount(HttpServletRequest request) {
        return Result.success(service.unreadCount(userId(request)));
    }

    @GetMapping("/blocked")
    public Result blocks(HttpServletRequest request) {
        return Result.success(service.blocks(userId(request)));
    }

    @PostMapping("/blocked")
    public Result block(@RequestBody MessageRequest.Block body, HttpServletRequest request) {
        service.block(userId(request), body);
        return Result.success();
    }

    @DeleteMapping("/blocked/{blockedId}")
    public Result unblock(@PathVariable Integer blockedId, HttpServletRequest request) {
        service.unblock(userId(request), blockedId);
        return Result.success();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) { return Result.error("422", error.getMessage()); }

    private Integer userId(HttpServletRequest request) {
        Integer id = (Integer) request.getAttribute("adminId");
        User user = id == null ? null : users.selectById(id);
        if (user == null || !user.getUsername().equals(request.getAttribute("username"))
                || "禁用".equals(user.getStatus())) {
            throw new IllegalArgumentException("请使用有效的用户账号登录");
        }
        return id;
    }
}
