package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.PhoneAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PhoneAuthController {
    private final PhoneAuthService service;
    private final UserMapper users;

    public PhoneAuthController(PhoneAuthService service, UserMapper users) {
        this.service = service;
        this.users = users;
    }

    public record Send(String phone, Boolean consent) {}
    public record Verify(String phone, String challengeId, String code, Boolean consent, String nickname) {}

    @GetMapping("/wx/phone/config")
    public Result config() {
        return Result.success(service.configView());
    }

    @PostMapping("/wx/phone/send")
    public Result send(@RequestBody Send body, HttpServletRequest request) {
        return Result.success(service.send(body.phone(), null, Boolean.TRUE.equals(body.consent()), request.getRemoteAddr()));
    }

    @PostMapping("/wx/phone/login")
    public Result login(@RequestBody Verify body) {
        return Result.success(service.login(body.phone(), body.challengeId(), body.code(), Boolean.TRUE.equals(body.consent()), body.nickname()));
    }

    @GetMapping("/member/auth/phone")
    public Result status(HttpServletRequest request) {
        return Result.success(service.status(userId(request)));
    }

    @PostMapping("/member/auth/phone/send")
    public Result sendBinding(@RequestBody Send body, HttpServletRequest request) {
        return Result.success(service.send(body.phone(), userId(request), Boolean.TRUE.equals(body.consent()), request.getRemoteAddr()));
    }

    @PostMapping("/member/auth/phone/bind")
    public Result bind(@RequestBody Verify body, HttpServletRequest request) {
        return Result.success(service.bind(body.phone(), body.challengeId(), body.code(), userId(request), Boolean.TRUE.equals(body.consent())));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) {
        return Result.error("422", error.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result malformed() {
        return Result.error("422", "请求数据格式有误，请重新填写手机号和验证码");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public Result conflict() {
        return Result.error("422", "手机号绑定状态已变化，请刷新后重试；不会自动合并账号");
    }

    private Integer userId(HttpServletRequest request) {
        if (!"USER".equals(request.getAttribute("role"))
                || !(request.getAttribute("adminId") instanceof Integer id)) {
            throw new IllegalArgumentException("请使用有效的用户账号登录");
        }
        User user = users.selectById(id);
        if (user == null || !user.getUsername().equals(request.getAttribute("username")) || "禁用".equals(user.getStatus())) {
            throw new IllegalArgumentException("请使用有效的用户账号登录");
        }
        return id;
    }
}
