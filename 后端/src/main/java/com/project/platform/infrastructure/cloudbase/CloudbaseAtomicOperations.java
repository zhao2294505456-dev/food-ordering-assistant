package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.util.Map;

/** 一次远程业务调用；业务异常在数据库函数内整体回滚后返回。 */
@Component
@Profile("cloudbase-http")
public class CloudbaseAtomicOperations {
    private final CloudbasePostgresHttpClient client;
    public CloudbaseAtomicOperations(CloudbasePostgresHttpClient client) { this.client = client; }
    public JsonNode call(String operation, Object arguments, Object extra) {
        JsonNode result = client.callFunction("campus_atomic", Map.of("p_operation", operation, "p_args", arguments,
                "p_extra", extra == null ? Map.of() : extra));
        if (result.hasNonNull("businessError")) {
            if (result.path("retryable").asBoolean())
                throw new org.springframework.dao.PessimisticLockingFailureException("操作发生并发冲突，请刷新后核对并重试");
            throw new IllegalArgumentException(result.path("businessError").asText("操作未完成，请刷新后重试"));
        }
        if (!result.has("data")) throw new IllegalStateException("数据库业务函数返回格式无效");
        return result.get("data");
    }
}
