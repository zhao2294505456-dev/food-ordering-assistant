package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * CloudBase PG 官方 HTTP 数据面客户端；仅供后端持有服务端 API Key 调用。
 *
 * 单次 SQL 请求是独立事务，不能用多次 executeSql 模拟 Spring/JDBC 事务。
 * 多表业务写入必须封装为一次 callFunction，在数据库函数中完成行锁、校验及写入。
 * 目前不注册为 Spring Bean；业务函数及其回归完成前不接管既有数据访问。
 */
public final class CloudbasePostgresHttpClient {
    private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() {};
    private static final int MAX_RESPONSE_CHARS = 16 * 1024 * 1024;
    private final URI base;
    private final String apiKey;
    private final ObjectMapper json;
    private final HttpClient http;

    public CloudbasePostgresHttpClient(String envId, String apiKey, ObjectMapper json) {
        this(envId, apiKey, json, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    public CloudbasePostgresHttpClient(String envId, String apiKey, ObjectMapper json, HttpClient http) {
        if (envId == null || !envId.matches("[a-z0-9][a-z0-9-]{2,79}"))
            throw new IllegalArgumentException("CloudBase 环境 ID 格式无效");
        if (apiKey == null || apiKey.isBlank() || apiKey.contains("\r") || apiKey.contains("\n"))
            throw new IllegalArgumentException("请配置服务端 CloudBase API Key");
        this.base = URI.create("https://" + envId + ".api.tcloudbasegateway.com");
        this.apiKey = apiKey;
        this.json = json.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.http = java.util.Objects.requireNonNull(http);
        if(http.followRedirects()!=HttpClient.Redirect.NEVER) throw new IllegalArgumentException("数据库请求不允许跟随重定向");
    }

    /** 一条参数化数据语句；建表及迁移使用管理面，事务性业务使用 callFunction。 */
    public List<Map<String, Object>> executeSql(String sql, List<?> parameters) {
        if (sql == null || sql.isBlank() || sql.contains(";")
                || !sql.stripLeading().matches("(?is)^(SELECT|WITH|INSERT|UPDATE|DELETE)\\b.*"))
            throw new IllegalArgumentException("仅接受单条参数化数据语句；事务写入请调用数据库函数");
        List<Object> values = new ArrayList<>();
        if (parameters != null) for (Object value : parameters) values.add(parameter(value));
        JsonNode response = post("/v1/rdb/exec-pgsql", Map.of("sql", sql, "parameters", values));
        if (!response.isArray()) throw failure("INVALID_RESPONSE", 502, null);
        return json.convertValue(response, ROWS);
    }

    /** 一次调用对应 PostgreSQL 内的一次事务；函数名限定为本项目命名空间。 */
    public JsonNode callFunction(String function, Map<String, ?> arguments) {
        if (function == null || !function.matches("campus_[a-z][a-z0-9_]{0,54}"))
            throw new IllegalArgumentException("数据库函数名称无效");
        return post("/v1/rdb/rest/rpc/" + function,
                arguments == null ? Map.of() : new LinkedHashMap<>(arguments));
    }

    private Object parameter(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean) return value;
        if (value instanceof Double number && !Double.isFinite(number)
                || value instanceof Float decimal && !Float.isFinite(decimal))
            throw new IllegalArgumentException("数据库数值参数无效");
        if (value instanceof Number) return value;
        if (value instanceof byte[] bytes) return "\\x" + HexFormat.of().formatHex(bytes);
        if (value instanceof TemporalAccessor) return value.toString();
        if (value instanceof java.sql.Timestamp stamp) return stamp.toLocalDateTime().toString();
        if (value instanceof java.sql.Date date) return date.toLocalDate().toString();
        throw new IllegalArgumentException("不支持的数据库参数类型");
    }

    private JsonNode post(String path, Object body) {
        String requestId = UUID.randomUUID().toString();
        try {
            HttpRequest request = HttpRequest.newBuilder(base.resolve(path))
                    .timeout(Duration.ofSeconds(45))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-Request-Id", requestId)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String text = response.body();
            if (text == null || text.length() > MAX_RESPONSE_CHARS)
                throw failure("INVALID_RESPONSE", 502, requestId);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String code = "UPSTREAM_ERROR";
                try {
                    JsonNode error = json.readTree(text);
                    String candidate = error.path("code").asText();
                    if (candidate.matches("[A-Z0-9_]{1,64}")) code = candidate;
                } catch (IOException ignored) { /* 不回显服务端错误正文、SQL、参数或凭据。 */ }
                throw failure(code, response.statusCode(), requestId);
            }
            JsonNode result = json.readTree(text);
            if (result == null) throw failure("INVALID_RESPONSE", 502, requestId);
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure("REQUEST_INTERRUPTED", 503, requestId);
        } catch (IOException e) {
            // 原始响应可能包含 SQL 和业务材料，不把原异常串联到对外日志/错误响应。
            throw failure("UPSTREAM_UNAVAILABLE", 503, requestId);
        }
    }

    private static DatabaseAccessException failure(String code, int status, String requestId) {
        return new DatabaseAccessException(code, status, requestId);
    }

    public static final class DatabaseAccessException extends RuntimeException {
        private final String code;
        private final int status;
        private final String requestId;

        private DatabaseAccessException(String code, int status, String requestId) {
            super("数据库请求未完成（" + code + "）");
            this.code = code;
            this.status = status;
            this.requestId = requestId;
        }

        public String code() { return code; }
        public int status() { return status; }
        public String requestId() { return requestId; }
    }
}
