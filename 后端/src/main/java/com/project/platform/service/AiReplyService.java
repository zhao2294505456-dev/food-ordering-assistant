package com.project.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 智能回复：调用豆包（火山方舟 OpenAI 兼容接口）生成 3 条候选回复。
 * key 从环境变量 DOUBAO_API_KEY 读取，不写死在源码；未配置或调用失败时抛 422 业务错误。
 */
@Service
public class AiReplyService {
    private static final String SYSTEM_PROMPT =
            "你是校园拼单助手的智能回复助手。根据用户给出的拼单信息和最近对话，生成 3 条简短、自然、礼貌的中文候选回复，" +
            "供用户点选后发送给拼单搭子。每条不超过 30 字，语气像普通大学生。只输出 3 条，用换行分隔，不要编号、不要引号、不要解释。";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final Map<Integer, Deque<Long>> requests = new ConcurrentHashMap<>();

    public List<String> suggest(Integer userId, String context) {
        rateLimit(userId);
        String key = env("DOUBAO_API_KEY");
        if (key.isBlank()) throw new IllegalArgumentException("未配置 AI 密钥，请先在本地配置里填写豆包 key");
        String model = env("DOUBAO_MODEL", "doubao-seed-evolving");
        String baseUrl = env("DOUBAO_BASE_URL", "https://ark.cn-beijing.volces.com/api/v3/chat/completions");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", context)
        ));
        body.put("max_tokens", 300);
        body.put("temperature", 0.7);

        int status;
        String responseBody;
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + key)
                    .timeout(Duration.ofSeconds(25))
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            status = response.statusCode();
            responseBody = response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("AI 服务暂时不可用，请稍后再试");
        } catch (Exception e) {
            throw new IllegalArgumentException("AI 服务暂时不可用，请稍后再试");
        }

        if (status == 401 || status == 403) throw new IllegalArgumentException("AI 密钥无效，请检查配置");
        if (status == 429) throw new IllegalArgumentException("AI 额度已用完或请求太频繁");
        if (status != 200) throw new IllegalArgumentException(describeError(status, responseBody));

        return parse(extractContent(responseBody));
    }

    private String describeError(int status, String body) {
        if (status == 404 && body != null) {
            if (body.contains("ModelNotOpen")) return "该豆包模型未开通，请到火山方舟控制台开通后重试";
            if (body.contains("InvalidEndpointOrModel")) return "豆包模型名无效，请填写正确的模型 ID";
        }
        return "AI 服务异常，请稍后再试";
    }

    private String extractContent(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            return root.path("choices").path(0).path("message").path("content").asText("");
        } catch (Exception e) {
            return "";
        }
    }

    private List<String> parse(String content) {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("AI 未返回内容，请稍后再试");
        List<String> candidates = new ArrayList<>();
        for (String line : content.split("\\n")) {
            String candidate = line.trim().replaceFirst("^[0-9]{1,2}[.、)）]\\s*", "").trim();
            if (!candidate.isEmpty()) candidates.add(candidate);
            if (candidates.size() >= 3) break;
        }
        if (candidates.isEmpty()) candidates.add(content.trim());
        return candidates;
    }

    private void rateLimit(Integer userId) {
        long now = System.currentTimeMillis();
        Deque<Long> times = requests.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > 60_000L) times.pollFirst();
            if (times.size() >= 5) throw new IllegalArgumentException("操作太频繁，稍后再试");
            times.addLast(now);
        }
    }

    private String env(String name) { return System.getenv().getOrDefault(name, ""); }
    private String env(String name, String def) { return System.getenv().getOrDefault(name, def); }
}
