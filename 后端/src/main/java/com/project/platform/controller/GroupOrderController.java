package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.dto.GroupOrderRequest;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import com.project.platform.service.GroupOrderService;
import com.project.platform.service.GroupManagementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;

@RestController
@RequestMapping("/member/group-orders")
public class GroupOrderController {
    private final GroupOrderService service;
    private final UserMapper users;
    private final GroupManagementService management;
    private final ObjectMapper json;

    public GroupOrderController(GroupOrderService service, UserMapper users, GroupManagementService management, ObjectMapper json) {
        this.service = service;
        this.users = users;
        this.management = management;
        this.json = json;
    }

    @GetMapping
    public Result list(@RequestParam(defaultValue = "pool") String scope,
                       @RequestParam(defaultValue = "20") int limit,
                       @RequestParam(required = false) String cursor,
                       @RequestParam(required = false) BigDecimal lat,
                       @RequestParam(required = false) BigDecimal lng,
                       @RequestParam(required = false) Double radius,
                       @RequestParam(required = false) Integer page,
                       @RequestParam(required = false) Integer size,
                       HttpServletRequest request) {
        if (java.util.List.of("created", "joined", "hidden").contains(scope)) return Result.success(management.list(scope,userId(request),limit,cursor));
        if (!"pool".equals(scope) && !"mine".equals(scope)) throw new IllegalArgumentException("列表范围无效");
        return Result.success(service.list(userId(request), "mine".equals(scope), lat, lng, radius, page, size));
    }

    @GetMapping("/{id}/management")
    public Result management(@PathVariable String id, HttpServletRequest request) { return Result.success(management.view(id,userId(request))); }

    @PutMapping("/{id}/publication")
    public Result publication(@PathVariable String id, @RequestHeader(value="Idempotency-Key",required=false) String key,
                              @RequestBody JsonNode node, HttpServletRequest request) {
        var required=java.util.Set.of("expectedVersion","shopName","demand","pickupPoint","meituanUrl","taobaoUrl","deadline");
        if(!node.isObject() || node.size()!=required.size()) throw new IllegalArgumentException("请完整提交发布字段");
        for(String field:required) if(!node.has(field)) throw new IllegalArgumentException("请完整提交发布字段");
        if(!node.get("expectedVersion").isIntegralNumber() || !node.get("expectedVersion").canConvertToLong() || node.get("expectedVersion").longValue()<1)
            throw new IllegalArgumentException("版本格式无效");
        for(String field:java.util.List.of("shopName","demand","pickupPoint","meituanUrl","taobaoUrl"))
            if(!node.get(field).isTextual()) throw new IllegalArgumentException("发布字段格式无效");
        if(!node.get("deadline").isNull() && !node.get("deadline").isTextual()) throw new IllegalArgumentException("截止时间格式无效");
        java.time.LocalDateTime deadline=parseDeadline(node.get("deadline"));
        var body=new GroupManagementService.Publication(node.get("expectedVersion").longValue(),node.get("shopName").textValue(),
                node.get("demand").textValue(),node.get("pickupPoint").textValue(),node.get("meituanUrl").textValue(),node.get("taobaoUrl").textValue(),deadline);
        return managedWrite(() -> management.publication(id,userId(request),key,body));
    }

    @PostMapping("/{id}/management/{action:pause|resume|cancel|hide|restore}")
    public Result action(@PathVariable String id, @PathVariable String action,
                         @RequestHeader(value="Idempotency-Key",required=false) String key,
                         @RequestBody GroupManagementService.Action body, HttpServletRequest request) {
        return managedWrite(() -> management.action(id,userId(request),key,action,body));
    }

    @PostMapping("/{id}/management/confirm")
    public Result confirm(@PathVariable String id, @RequestHeader(value="Idempotency-Key",required=false) String key,
                          @RequestBody GroupManagementService.Confirmation body, HttpServletRequest request) {
        return managedWrite(() -> management.confirm(id,userId(request),key,body));
    }

    @PostMapping
    public Result create(@RequestBody JsonNode node, HttpServletRequest request) {
        if(!node.isObject()) throw new IllegalArgumentException("发布数据格式有误");
        var deadline=parseDeadline(node.get("deadline"));
        try {
            var body=json.treeToValue(node,GroupOrderRequest.Create.class);
            return Result.success(service.create(userId(request),new GroupOrderRequest.Create(body.shopName(),body.demand(),body.pickupPoint(),body.meituanUrl(),body.taobaoUrl(),deadline,body.pickupLat(),body.pickupLng())));
        } catch(com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("发布数据格式有误"); }
    }

    @GetMapping("/{id}")
    public Result detail(@PathVariable String id, HttpServletRequest request) {
        return Result.success(service.detail(id, userId(request)));
    }

    @PostMapping("/{id}/join")
    public Result join(@PathVariable String id, HttpServletRequest request) {
        return Result.success(service.join(id, userId(request)));
    }

    @PostMapping("/{id}/ready")
    public Result ready(@PathVariable String id, HttpServletRequest request) {
        return Result.success(service.ready(id, userId(request)));
    }

    @PostMapping("/{id}/leave")
    public Result leave(@PathVariable String id, @RequestHeader(value="Idempotency-Key",required=false) String key,
                        @RequestBody JsonNode node, HttpServletRequest request) {
        if(!node.isObject() || node.size()!=1 || !node.has("expectedVersion") || !node.get("expectedVersion").isIntegralNumber()
                || !node.get("expectedVersion").canConvertToLong() || node.get("expectedVersion").longValue()<1)
            throw new IllegalArgumentException("请只提交有效的拼单版本");
        return managedWrite(() -> management.leave(id,userId(request),key,node.get("expectedVersion").longValue()));
    }

    @PutMapping("/{id}/checkout")
    public Result checkout(@PathVariable String id, @RequestBody GroupOrderRequest.Checkout body,
                           HttpServletRequest request) {
        return Result.success(service.checkout(id, userId(request), body));
    }

    @PostMapping("/{id}/ordered")
    public Result ordered(@PathVariable String id, @RequestBody GroupOrderRequest.Ordered body,
                          HttpServletRequest request) {
        return Result.success(service.ordered(id, userId(request), body));
    }

    // 新模块使用422表示业务校验失败，避免旧客户端把业务错误当作登录失效。
    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) {
        String msg=error.getMessage()==null ? "请求无效" : error.getMessage();
        String reason;
        if(msg.contains("幂等") && msg.contains("其他操作")) reason="IDEMPOTENCY_CONFLICT";
        else if(msg.contains("幂等请求编号已使用")) reason="IDEMPOTENCY_CONFLICT";
        else if(msg.contains("已更新") || msg.contains("版本过旧")) reason="STALE_VERSION";
        else if(msg.contains("重新确认")) reason="CONFIRMATION_REQUIRED";
        else if(msg.contains("不存在或无权") || msg.contains("仅发起人")) reason="NOT_FOUND_OR_FORBIDDEN";
        else if(msg.contains("举报")) reason="ACTIVE_REPORT";
        else if(msg.contains("存在下单") || msg.contains("存在账单")) reason="EXTERNAL_ORDER_RECORDED";
        else if(msg.contains("格式无效") || msg.contains("长度无效")) reason="INVALID_REQUEST";
        else if(msg.contains("状态") || msg.contains("已结束") || msg.contains("截止") || msg.contains("暂停") || msg.contains("锁单") || msg.contains("确认清单")) reason="INVALID_STATE";
        else reason="INVALID_REQUEST";
        Result result=Result.error("422",msg); result.setData(java.util.Map.of("reasonCode",reason)); return result;
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public Result malformed() { return invalid(new IllegalArgumentException("发布数据格式无效，请检查截止日期和时间")); }

    private Result managedWrite(java.util.function.Supplier<?> operation) {
        try { return Result.success(operation.get()); }
        catch(org.springframework.dao.PessimisticLockingFailureException e) {
            Result result=Result.error("422","操作发生并发冲突，请刷新后核对并重试");
            result.setData(java.util.Map.of("reasonCode","CONCURRENT_RETRY"));
            return result;
        }
    }

    private Integer userId(HttpServletRequest request) {
        Integer id = (Integer) request.getAttribute("adminId");
        User user = id == null ? null : users.selectById(id);
        if (user == null || !user.getUsername().equals(request.getAttribute("username"))
                || "禁用".equals(user.getStatus())) {
            throw new IllegalArgumentException("请使用有效的用户账号登录");
        }
        return id;
    }
    private java.time.LocalDateTime parseDeadline(JsonNode node) {
        if(node==null || node.isNull()) return null;
        if(!node.isTextual()) throw new IllegalArgumentException("截止时间格式无效");
        try {
            var fmt=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT);
            return java.time.LocalDateTime.parse(node.textValue(),fmt);
        } catch(java.time.DateTimeException e) { throw new IllegalArgumentException("截止时间格式无效"); }
    }
}
