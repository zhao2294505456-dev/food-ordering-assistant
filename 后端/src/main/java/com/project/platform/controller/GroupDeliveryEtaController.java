package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupDeliveryEtaService;
import jakarta.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestController
@RequestMapping("/member/group-orders/{id}/delivery-eta")
public class GroupDeliveryEtaController {
    private final GroupDeliveryEtaService service;
    private final UserMapper users;
    public GroupDeliveryEtaController(GroupDeliveryEtaService service,UserMapper users) { this.service=service; this.users=users; }
    private Integer actor(HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        if(!"USER".equals(request.getAttribute("role")) || !(request.getAttribute("adminId") instanceof Integer id)) throw new IllegalArgumentException("请使用有效用户账号登录");
        var user=users.selectById(id);
        if(user==null || "禁用".equals(user.getStatus()) || !user.getUsername().equals(request.getAttribute("username"))) throw new IllegalArgumentException("请使用有效用户账号登录");
        return id;
    }
    @GetMapping public Result get(@PathVariable String id,HttpServletRequest request,HttpServletResponse response) { return Result.success(service.get(id,actor(request,response))); }
    @PutMapping public Result save(@PathVariable String id,@RequestBody GroupDeliveryEtaService.Save body,HttpServletRequest request,HttpServletResponse response) { return Result.success(service.save(id,actor(request,response),body)); }
    @DeleteMapping public Result clear(@PathVariable String id,@RequestParam Long version,HttpServletRequest request,HttpServletResponse response) { return Result.success(service.clear(id,actor(request,response),version)); }
    @PostMapping("/recognize") public Result recognize(@PathVariable String id,@RequestParam("file") MultipartFile file,HttpServletRequest request,HttpServletResponse response) { return Result.success(service.recognize(id,actor(request,response),file)); }
    @ExceptionHandler(IllegalArgumentException.class) public Result invalid(IllegalArgumentException ex,HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); return Result.error("422",ex.getMessage()); }
    @ExceptionHandler(HttpMessageNotReadableException.class) public Result malformed(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); return Result.error("422","预计送达日期格式无效，请重新填写"); }
}
