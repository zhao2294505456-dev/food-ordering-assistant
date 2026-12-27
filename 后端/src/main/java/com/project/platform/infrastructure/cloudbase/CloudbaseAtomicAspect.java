package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.project.platform.dto.GroupBillRequest;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.service.*;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.lang.reflect.InvocationTargetException;
import java.util.*;

/** 在 Spring JDBC 事务启动前，将明确适配的业务操作分派为一次数据库 RPC。 */
@Aspect
@Component
@Profile("cloudbase-http")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CloudbaseAtomicAspect {
    private final CloudbaseAtomicOperations remote;
    private final ObjectMapper json;
    private final org.springframework.beans.factory.ObjectProvider<GroupOrderMapper> groups;
    private final BeanFactory beans;
    private static final Set<String> SERVICES = Set.of("GroupOrderService", "GroupSelectionService", "GroupBillService",
            "GroupManagementService", "GroupCollectionService", "GroupBillScreenshotService", "GroupDeliveryLinkService",
            "GroupDeliveryEtaService", "GroupReportService", "GroupNotificationService", "MessageService", "DingdingFactsService", "AssistantService");

    public CloudbaseAtomicAspect(CloudbaseAtomicOperations remote, ObjectMapper json, org.springframework.beans.factory.ObjectProvider<GroupOrderMapper> groups, BeanFactory beans) {
        this.remote = remote;
        var postgresDates = new com.fasterxml.jackson.databind.module.SimpleModule("cloudbase-postgresql-dates");
        postgresDates.addDeserializer(java.time.LocalDateTime.class, new com.fasterxml.jackson.databind.deser.std.StdDeserializer<java.time.LocalDateTime>(java.time.LocalDateTime.class) {
            @Override public java.time.LocalDateTime deserialize(com.fasterxml.jackson.core.JsonParser parser, com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
                String value=parser.getValueAsString();
                try { return java.time.LocalDateTime.parse(value.replace(' ','T')); }
                catch(java.time.DateTimeException error) { throw context.weirdStringException(value,java.time.LocalDateTime.class,"数据库时间格式无效"); }
            }
        });
        this.json = json.copy().registerModule(postgresDates); this.groups = groups; this.beans = beans;
    }

    @Around("@annotation(transaction)")
    public Object invoke(ProceedingJoinPoint point, Transactional transaction) throws Throwable {
        var method = ((MethodSignature) point.getSignature()).getMethod();
        String service = org.springframework.util.ClassUtils.getUserClass(point.getTarget()).getSimpleName();
        String operation = service + "." + method.getName();
        Object[] args = point.getArgs();
        // 认证材料沿用控制器原有的号码/图片校验，再经新增分支执行一次 RPC。
        if (service.equals("IdentityDemoController")) return invokeTarget(point, method, args);
        // 短信服务通过专用RPC预留、外部服务调用和带租约的原子提交协调，不启动JDBC事务。
        if (service.equals("PhoneAuthService")) return invokeTarget(point, method, args);
        if (!SERVICES.contains(service)) return point.proceed(); // 未适配的 JDBC 事务由数据源明确拒绝。
        if (transaction.propagation() == org.springframework.transaction.annotation.Propagation.MANDATORY)
            throw new IllegalStateException("业务提醒必须在数据库业务事务内记录");

        Object[] prepared = args.clone();
        byte[] png = null;
        if (operation.equals("GroupCollectionService.save")) {
            png = GroupCollectionService.normalize((MultipartFile) args[2]); prepared[2] = Base64.getEncoder().encodeToString(png);
        } else if (operation.equals("GroupBillScreenshotService.save")) {
            png = GroupBillScreenshotService.normalize((MultipartFile) args[2]); prepared[2] = Base64.getEncoder().encodeToString(png);
        }
        if (operation.equals("GroupReportService.review"))
            prepared[1] = Map.of("id", ((com.project.platform.entity.Admin) args[1]).getId());

        ArrayNode payload = json.valueToTree(prepared);
        Map<String, Object> extra = new LinkedHashMap<>();
        if (operation.equals("GroupOrderService.create") || operation.equals("GroupOrderService.checkout") || operation.equals("GroupManagementService.publication")) {
            int bodyIndex = operation.equals("GroupOrderService.create") ? 1 : operation.equals("GroupManagementService.publication") ? 3 : 2;
            ObjectNode body = (ObjectNode) payload.get(bodyIndex);
            body.put("meituanUrl", CheckoutLinkValidator.normalize(body.path("meituanUrl").asText(""), "meituan"));
            body.put("taobaoUrl", CheckoutLinkValidator.normalize(body.path("taobaoUrl").asText(""), "taobao"));
        }
        if (operation.equals("GroupDeliveryLinkService.save")) {
            String normalized=CheckoutLinkValidator.normalizeOrderShareLink((String) args[2]);
            extra.put("normalizedUrl", normalized);
            payload.set(2,json.valueToTree(normalized.isEmpty()?"":((String)args[2]).trim()));
        }
        if (operation.equals("GroupBillService.publish"))
            extra.put("shares", BillCalculator.calculate(groups.getObject().members((String) args[0]), (GroupBillRequest.Publish) args[2]));

        var result = remote.call(operation, payload, extra);
        String gid = args.length > 0 && args[0] instanceof String id ? id : result.path("groupId").asText();
        if (service.equals("GroupOrderService")) {
            int actor = operation.equals("GroupOrderService.create") ? (Integer) args[0] : (Integer) args[1];
            return ((GroupOrderService) point.getTarget()).detail(result.path("groupId").asText(gid), actor);
        }
        if (service.equals("GroupSelectionService")) return beans.getBean(GroupOrderService.class).detail(gid, (Integer) args[1]);
        if (service.equals("GroupBillService")) return ((GroupBillService) point.getTarget()).detail(gid, (Integer) args[1]);
        if (service.equals("GroupCollectionService")) return ((GroupCollectionService) point.getTarget()).get(gid, (Integer) args[1]);
        if (service.equals("GroupBillScreenshotService")) return png;
        if (service.equals("GroupDeliveryLinkService")) return ((GroupDeliveryLinkService) point.getTarget()).get(gid, (Integer) args[1]);
        if (service.equals("GroupDeliveryEtaService")) return ((GroupDeliveryEtaService) point.getTarget()).get(gid, (Integer) args[1]);
        if (service.equals("AssistantService")) return ((AssistantService) point.getTarget()).offer(gid, (Integer) args[1]);
        if (service.equals("GroupReportService")) return ((GroupReportService) point.getTarget()).adminDetail(result.path("reportId").asText());
        if (method.getReturnType() == void.class) return null;
        try { return json.convertValue(result, json.getTypeFactory().constructType(method.getGenericReturnType())); }
        catch (IllegalArgumentException invalid) { throw new IllegalStateException("业务数据读取失败，请稍后重试"); }
    }

    private Object invokeTarget(ProceedingJoinPoint point, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try { return method.invoke(point.getTarget(), args); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }
}
