package com.project.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.config.SmsAuthProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/** 阿里云 PNVS RPC 接口；密钥、验证码和完整服务商响应不写日志、不返回浏览器。 */
@Service
public class AliyunSmsGateway implements SmsGateway {
    private static final Logger log = LoggerFactory.getLogger(AliyunSmsGateway.class);
    private final SmsAuthProperties config;
    private final ObjectMapper json;
    private final HttpClient client;

    @Autowired
    public AliyunSmsGateway(SmsAuthProperties config, ObjectMapper json) {
        this(config, json, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    AliyunSmsGateway(SmsAuthProperties config, ObjectMapper json, HttpClient client) {
        this.config = config;
        this.json = json;
        this.client = client;
    }

    @Override
    public void send(String phone, String purpose, String challengeId) {
        Map<String, String> values = common(phone, purpose, challengeId);
        values.put("SignName", config.getSignName());
        values.put("TemplateCode", "BIND".equals(purpose) ? config.getBindTemplate() : config.getLoginTemplate());
        values.put("TemplateParam", "{\"code\":\"##code##\",\"min\":\"5\"}");
        values.put("CodeType", "1");
        values.put("CodeLength", "6");
        values.put("ValidTime", "300");
        values.put("Interval", "60");
        values.put("DuplicatePolicy", "1");
        values.put("ReturnVerifyCode", "false");
        call("SendSmsVerifyCode", values);
    }

    @Override
    public boolean verify(String phone, String purpose, String challengeId, String code) {
        Map<String, String> values = common(phone, purpose, challengeId);
        values.put("VerifyCode", code);
        values.put("CaseAuthPolicy", "1");
        JsonNode result = call("CheckSmsVerifyCode", values);
        return "PASS".equals(result.path("Model").path("VerifyResult").asText());
    }

    private Map<String, String> common(String phone, String purpose, String challengeId) {
        return new TreeMap<>(Map.of(
                "PhoneNumber", phone,
                "CountryCode", "86",
                "SchemeName", config.scheme(purpose),
                "OutId", challengeId
        ));
    }

    private JsonNode call(String action, Map<String, String> values) {
        if (!config.aliyunReady()) {
            throw new IllegalArgumentException("阿里云短信服务尚未配置，请联系项目管理员");
        }
        try {
            values.putAll(Map.of(
                    "Action", action,
                    "Version", "2017-05-25",
                    "Format", "JSON",
                    "AccessKeyId", config.getAccessKeyId(),
                    "SignatureMethod", "HMAC-SHA1",
                    "SignatureVersion", "1.0",
                    "SignatureNonce", UUID.randomUUID().toString(),
                    "Timestamp", DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                            .withZone(ZoneOffset.UTC)
                            .format(Instant.now()),
                    "RegionId", "cn-hangzhou"
            ));
            if (config.getSecurityToken() != null && !config.getSecurityToken().isBlank()) {
                values.put("SecurityToken", config.getSecurityToken());
            }
            values.put("Signature", sign("POST", values, config.getAccessKeySecret()));
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://dypnsapi.aliyuncs.com/"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(query(values)))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode result = json.readTree(response.body());
            if (response.statusCode() != 200 || !"OK".equals(result.path("Code").asText()) || !result.path("Success").asBoolean()) {
                String code = result.path("Code").asText();
                // 仅记录服务商错误码，不记录请求参数、手机号、密钥或完整响应。
                String safeCode = code.matches("[A-Za-z0-9_.-]{1,100}") ? code : "UNKNOWN";
                log.warn("PNVS {} rejected: {}", action, safeCode);
                if ("CheckSmsVerifyCode".equals(action) && "isv.ValidateFail".equals(code)) {
                    throw new IllegalArgumentException("验证码错误或已失效，请检查最新短信或重新获取验证码");
                }
                if ("Forbidden.NoPermission".equals(code)) {
                    throw new IllegalArgumentException("短信服务尚无调用权限，请给该AccessKey所属RAM用户授权短信发送和核验权限");
                }
                if (Set.of("BUSINESS_LIMIT_CONTROL", "FREQUENCY_FAIL").contains(code)) {
                    throw new IllegalArgumentException("短信发送或核验过于频繁，请稍后再试");
                }
                throw new IllegalArgumentException("短信服务暂时不可用，请管理员检查开通状态、签名模板、权限及余额");
            }
            return result;
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("短信请求中断，请稍后重试");
        } catch (Exception error) {
            throw new IllegalArgumentException("短信服务连接失败，请稍后重试");
        }
    }

    static String sign(String method, Map<String, String> values, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec((secret + "&").getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        return Base64.getEncoder().encodeToString(
                mac.doFinal((method + "&%2F&" + encode(query(values))).getBytes(StandardCharsets.UTF_8))
        );
    }

    static String query(Map<String, String> values) {
        return new TreeMap<>(values).entrySet().stream()
                .filter(entry -> !"Signature".equals(entry.getKey()))
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"))
                + (values.containsKey("Signature") ? "&Signature=" + encode(values.get("Signature")) : "");
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }
}
